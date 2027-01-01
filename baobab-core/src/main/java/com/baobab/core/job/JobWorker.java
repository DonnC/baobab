package com.baobab.core.job;

import static com.baobab.core.utils.BaobabConstants.*;
import static com.baobab.core.utils.BaobabConstants.JobFields.*;

import com.baobab.core.audit.AuditCapturePolicy;
import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.audit.BaobabReference;
import com.baobab.core.document.BackgroundJob;
import com.baobab.core.exception.BaobabException;
import com.baobab.core.module.AppsTurnedOff;
import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.context.BaobabExecution;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.utils.BaobabUpgradeMaintenance;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.type.TypeReference;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.core.exception.BaobabJobException;
import static com.baobab.core.exception.BaobabJobException.Reason.*;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Bounded framework worker pool. Fair queue lanes are shared by ordinary and resumable jobs. */
@Component
public class JobWorker {
    private static final Logger LOG = LoggerFactory.getLogger(JobWorker.class);
    private final ApplicationContext context;
    private final BaobabJsonUtils json;
    private final BackgroundJobQueue queue;
    private final ExecutorService executor;
    private final Map<String, Semaphore> slots = new LinkedHashMap<>();
    private final Map<String, Integer> queueWorkers = new LinkedHashMap<>();
    private final ScheduledExecutorService timeouts = Executors.newSingleThreadScheduledExecutor(task -> { Thread thread = new Thread(task, "baobab-job-timeouts"); thread.setDaemon(true); return thread; });
    private final int workerLimit;
    /** Jobs running at once over all queues. */
    private final Semaphore running;
    private final AtomicInteger firstQueue = new AtomicInteger();
    private volatile boolean ready;
    @Value("${baobab.bootstrap.workspaceRoot:}") private String workspaceRoot = "";
    @Value("${baobab.scheduling.enabled:true}") private boolean schedulingEnabled = true;

    public JobWorker(ApplicationContext context, BaobabJsonUtils json, BackgroundJobQueue queue, int workers) {
        this(context, json, queue, new JobQueues("normal:" + workers), null);
    }
    @Autowired
    public JobWorker(ApplicationContext context, BaobabJsonUtils json, BackgroundJobQueue queue, JobQueues queues,
            @Autowired(required = false) DataSource dataSource) {
        this.context = context; this.json = json; this.queue = queue;
        Integer poolSize = JobCapacity.poolSize(dataSource);
        JobCapacity capacity = JobCapacity.fit(queues.workers(), poolSize);
        capacity.workers().forEach((name, count) -> { slots.put(name, new Semaphore(count)); queueWorkers.put(name, count); });
        this.workerLimit = capacity.limit();
        this.running = new Semaphore(workerLimit);
        int configured = queues.workers().values().stream().mapToInt(Integer::intValue).sum();
        if (workerLimit < configured) LOG.warn("Running at most {} background jobs at once ({}) instead of the configured {}: each needs {} of the {} pooled database connections. "
                + "Raise baobab.datasource.maximum-pool-size or lower baobab.jobs.queues.", workerLimit, capacity.workers(), configured, JobCapacity.CONNECTIONS_PER_JOB, poolSize);
        AtomicInteger sequence = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(Math.max(1, workerLimit), task -> {
            Thread thread = new Thread(task, "baobab-job-" + sequence.incrementAndGet()); thread.setDaemon(true); return thread;
        });
    }
    @EventListener(ContextRefreshedEvent.class) public void ready() { ready = true; }

    /** One waiting wake-up at a time: jobs added together are dispatched together. */
    private final AtomicBoolean waking = new AtomicBoolean();
    private final ExecutorService wakes = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "baobab-job-wake"); thread.setDaemon(true); return thread;
    });

    /**
     * A job added on this server starts once its transaction commits, without waiting for the next check, so the
     * regular check can be rare and an idle server barely touches the database.
     */
    @TransactionalEventListener(fallbackExecution = true)
    public void onQueued(JobQueuedEvent queued) {
        wake();
    }

    /**
     * Looks for waiting jobs now instead of at the next regular check, such as when another server added one. Calls
     * that come together are merged into one look.
     */
    public void wake() {
        // Not before the first regular check: baobab.jobs.initial-delay still holds the worker back after start.
        idleUntil = 0;
        idleFor = 0;
        if (!started || !waking.compareAndSet(false, true)) return;
        try {
            wakes.execute(() -> { waking.set(false); executeQueuedJobs(); });
        } catch (RejectedExecutionException closed) {
            waking.set(false);
        }
    }

    private volatile boolean started;
    /** While nothing waits, the regular check backs off: 10, 20, 40, then every {@code idle-poll-max} milliseconds. */
    private volatile long idleUntil;
    private volatile long idleFor;
    @Value("${baobab.jobs.poll-interval:10000}") private long pollInterval = 10000;
    @Value("${baobab.jobs.idle-poll-max:60000}") private long idlePollMax = 60000;

    /**
     * The regular check, a fallback for jobs added on other servers and jobs that become due. It first asks once
     * whether anything waits at all; while nothing does it checks less often, and a job added here resets that.
     */
    @Scheduled(fixedDelayString="${baobab.jobs.poll-interval:10000}", initialDelayString="${baobab.jobs.initial-delay:5000}")
    public void check() {
        started = true;
        if (!ready || !schedulingEnabled) return;
        long now = System.currentTimeMillis();
        if (now < idleUntil) return;
        if (!queue.anyWaiting()) {
            idleFor = Math.min(Math.max(idlePollMax, pollInterval), idleFor == 0 ? pollInterval : idleFor * 2);
            idleUntil = now + idleFor - pollInterval / 2;
            return;
        }
        idleUntil = 0;
        idleFor = 0;
        executeQueuedJobs();
    }

    public void executeQueuedJobs() {
        if (!ready || !schedulingEnabled || BaobabUpgradeMaintenance.isActive(Path.of(workspaceRoot))) return;
        // Start with another queue each time, so none is last whenever the queues share fewer slots than they have.
        var names = new ArrayList<>(slots.keySet());
        Collections.rotate(names, firstQueue.updateAndGet(index -> (index + 1) % names.size()));
        names.forEach(name -> dispatch(name, slots.get(name)));
    }
    private void dispatch(String name, Semaphore capacity) {
        while (capacity.tryAcquire()) {
            if (!running.tryAcquire()) { capacity.release(); return; }
            try {
                BackgroundJobQueue.Claim claim = queue.next(name);
                if (claim == null) { release(capacity); return; }
                executor.execute(() -> {
                    try { execute(claim); }
                    finally { release(capacity); if (!executor.isShutdown()) executeQueuedJobs(); }
                });
            } catch (RuntimeException failure) {
                release(capacity); LOG.error("Background job dispatch failed", failure); return;
            }
        }
    }
    private void release(Semaphore capacity) { running.release(); capacity.release(); }
    /** Execute one real queue claim synchronously, for isolated acceptance checks. */
    public boolean runNext() {
        for (String name : slots.keySet()) { var claim = queue.next(name); if (claim != null) { execute(claim); return true; } }
        return false;
    }
    private AuditRecorder audit;
    private List<AuditCapturePolicy> auditPolicies = List.of();
    @Autowired
    public void setAuditRecorder(AuditRecorder recorder, ObjectProvider<AuditCapturePolicy> policies) {
        this.audit=recorder;this.auditPolicies=policies.orderedStream().toList();
    }
    private ObservationRegistry observations = ObservationRegistry.NOOP;
    @Autowired(required = false)
    public void setObservations(ObservationRegistry observations) { this.observations = observations; }
    private void execute(BackgroundJobQueue.Claim claim) {
        // A job resolves its owner's permissions itself; it never inherits those of whoever dispatched it.
        try { BaobabExecution.current().withPermissions(null).run(() -> queue.execute(claim, job -> {
            var auditContext=AuditExecutionContext.job();
            BaobabExecution.current().withAudit(auditContext).run(() -> {
                auditContext.operationId=job.getName();auditContext.initiator=job.getOwner();
                if(audit!=null && auditPolicies.stream().allMatch(policy->policy.captureDocument(Resources.BACKGROUND_JOB))
                        && !Boolean.TRUE.equals(job.getData().putIfAbsent(AUDIT_STARTED,true))) {
                    audit.record(AuditEventRequest.builder()
                        .action(AuditFields.JOB_STARTED).category(AuditCategory.JOB)
                        .referenceType(Resources.BACKGROUND_JOB).referenceId(job.getId().toString()).referenceName(job.getName())
                        .operationId(job.getName()).initiator(job.getOwner()).source("job").build());
                }
                processJob(job, claim.recovered());
            });
        })); }
        catch (RuntimeException failure) { LOG.error("Background job execution interrupted: {}", claim.name(), failure); }
    }
    void processJob(BackgroundJob job, boolean recovered) {
        long started = System.nanoTime();
        JobExecutionBudget budget = null;
        Observation observation = Observation.createNotStarted(Metrics.JOB_OBSERVATION, observations)
                .contextualName("job " + job.getMethodName())
                .lowCardinalityKeyValue("job", ClassUtils.getShortName(String.valueOf(job.getJobClass())) + "." + job.getMethodName())
                .highCardinalityKeyValue("name", String.valueOf(job.getName())).start();
        Observation.Scope scope = observation.openScope();
        try {
            Object bean = context.getBean(job.getJobClass());
            Optional<String> off = AppsTurnedOff.appOfCode(ClassUtils.getUserClass(bean).getName());
            if (off.isPresent()) throw new BaobabJobException(INVALID_HANDLER, AppsTurnedOff.refusal(off.get()));
            Method method = JobMethods.find(bean, job.getMethodName());
            BaobabJob contract = AnnotatedElementUtils.findMergedAnnotation(method, BaobabJob.class);
            if (recovered && !contract.resumable()) throw new BaobabJobException(INTERRUPTED, "Interrupted ordinary job; reconcile its effects before queuing it again");
            Map<String,Object> args = job.getArgumentsJson() == null || job.getArgumentsJson().isBlank() ? Map.of()
                    : json.read(job.getArgumentsJson(), new TypeReference<>() {});
            budget = new JobExecutionBudget(job, timeouts);
            JobContext execution = new JobContext(job, json, args, budget);
            Object result = method.getParameterCount() == 0 ? method.invoke(bean) : method.invoke(bean, method.getParameterTypes()[0] == JobContext.class ? execution : args);
            budget.check();
            if (result != null && !(result instanceof JobResult) && !(result instanceof JobContinuation)) throw new BaobabJobException(INVALID_RESULT, "Return JobResult for stored outputs");
            if (result instanceof JobContinuation && !contract.resumable()) throw new BaobabJobException(INVALID_RESULT, "JobContinuation requires resumable=true");
            if (result instanceof JobResult output) execution.result(output);
            if (contract.resumable() && !(result instanceof JobContinuation)) throw new BaobabJobException(INVALID_RESULT, "A resumable @BaobabJob must return JobContinuation");
            if (result instanceof JobContinuation step) {
                job.setProgress(step.complete() ? 100 : Math.min(99, step.progress()));
                job.setStatus(step.complete() ? JOB_STATUS_COMPLETED : JOB_STATUS_QUEUED);
                if (step.nextArguments() != null) job.setArgumentsJson(json.writeBounded(step.nextArguments(), JobContext.MAX_JSON_BYTES));
            } else { job.setStatus(JOB_STATUS_COMPLETED); job.setProgress(100); }
            job.setErrorLog(null);
            budget.check();
        } catch (Exception error) {
            Throwable failure = error instanceof InvocationTargetException invocation && invocation.getCause() != null ? invocation.getCause() : error;
            if (!(failure instanceof BaobabException)) failure = new BaobabJobException(EXECUTION_FAILED, "Background job execution failed", failure);
            if (budget != null && budget.expired()) failure = new BaobabJobException(TIMEOUT, "Job execution duration exceeded", failure);
            observation.error(failure);
            job.getData().remove(RESULT_JSON);
            job.setStatus(JOB_STATUS_FAILED); job.setErrorLog(BaobabExceptionLogger.stackTraceOf(failure));
            LOG.error("Background job failed: {}", job.getName(), failure);
            try {
                var logger = context.getBeanProvider(BaobabExceptionLogger.class).getIfAvailable();
                if (logger != null) logger.logAsync(BaobabExceptionLogger.ExceptionLogCommand.builder("Background job failed: " + job.getName())
                        .source("job").referenceType("BackgroundJob").referenceId(job.getId()).throwable(failure).build());
            } catch (Exception loggingFailure) { LOG.warn("Could not record job failure", loggingFailure); }
            notifyFailure(job, failure);
        } finally {
            if (budget != null) budget.close();
            scope.close();
            observation.stop();
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            long used = ((Number) job.getData().getOrDefault(EXECUTION_MILLIS, 0L)).longValue();
            job.getData().put(EXECUTION_MILLIS, used + elapsed);
        }
    }
    /** Tells the person who started the job that it failed, in their Desk inbox. */
    private void notifyFailure(BackgroundJob job, Throwable failure) {
        String owner = job.getOwner();
        if (owner == null || !owner.contains("@") || BaobabConstants.DEFAULT_ACTOR.equals(owner)) return;
        try {
            var sender = context.getBeanProvider(BaobabNotifications.class).getIfAvailable();
            if (sender == null) return;
            Object label = job.getData().get(BaobabConstants.JobFields.LABEL);
            sender.notify(SystemEvents.JOB_FAILED)
                    .to(Recipient.user(owner))
                    .document(BaobabConstants.Resources.BACKGROUND_JOB, job.getName())
                    .data("label", label != null ? label.toString() : job.getMethodName())
                    .data("error", (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage())
                            + BaobabReference.current().map(reference -> " (" + reference + ")").orElse(""))
                    .source("system")
                    .key("job-failed:" + job.getName())
                    .send();
        } catch (RuntimeException notifying) { LOG.warn("Could not notify {} that job {} failed: {}", owner, job.getName(), notifying.getMessage()); }
    }
    public int activeWorkers() { return workerLimit - running.availablePermits(); }

    /** Workers this server runs for one queue, after fitting them to the connection pool; 0 for a queue it has none for. */
    public int workers(String queue) { return queueWorkers.getOrDefault(queue, 0); }

    /** Busy workers of one queue on this server, at most {@link #workers(String)}. */
    public int activeWorkers(String queue) {
        Semaphore free = slots.get(queue);
        return free == null ? 0 : workers(queue) - free.availablePermits();
    }

    /** Workers this server runs across all queues. */
    public int workerLimit() { return workerLimit; }
    @PreDestroy public void close() {
        ready = false;
        timeouts.shutdownNow();
        wakes.shutdownNow();
        executor.shutdown();
        try { if (!executor.awaitTermination(5, TimeUnit.SECONDS)) executor.shutdownNow(); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); executor.shutdownNow(); }
    }
}
