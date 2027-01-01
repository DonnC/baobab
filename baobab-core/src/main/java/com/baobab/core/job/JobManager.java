package com.baobab.core.job;

import static com.baobab.core.utils.BaobabConstants.*;
import static com.baobab.core.utils.BaobabConstants.JobFields.*;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.exception.BaobabJobException;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.AppsTurnedOff;
import com.baobab.core.utils.BaobabJsonUtils;
import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Optional;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Helper to easily push jobs into the BackgroundJob queue.
 */
@Service
@RequiredArgsConstructor
public class JobManager {

    private final BaobabJsonUtils json;
    private final BackgroundJobService jobService;
    private final JobQueues queues;
    private final ApplicationContext context;

    public String enqueue(String beanName, String methodName) { return enqueue(beanName, methodName, Map.of()); }

    /** Whether the job bean belongs to an app that is turned off; its schedules then wait without queueing. */
    public boolean turnedOff(String beanName) {
        if (!AppsTurnedOff.any() || beanName == null || !context.containsBean(beanName)) return false;
        Class<?> type = context.getType(beanName);
        return type != null && AppsTurnedOff.code(ClassUtils.getUserClass(type));
    }

    public String enqueue(String beanName, String methodName, Map<String, Object> args) {
        var method = JobMethods.find(context, beanName, methodName);
        var contract = AnnotatedElementUtils.findMergedAnnotation(method, BaobabJob.class);
        return enqueue(beanName, methodName, args, JobOptions.builder().queue(contract.queue())
                .label(contract.label().isBlank() ? null : contract.label())
                .timeout(contract.timeoutMillis() == 0 ? null : Duration.ofMillis(contract.timeoutMillis())).build());
    }

    @Transactional
    public String enqueue(String beanName, String methodName, Map<String, Object> args, JobOptions options) {
        if (beanName == null || beanName.isBlank() || beanName.length() > 140 || methodName == null || methodName.isBlank() || methodName.length() > 140) throw new BaobabValidationException("A job needs a valid bean and method name");
        if (options == null) options = JobOptions.defaults();
        JobMethods.find(context, beanName, methodName);
        queues.require(options.queue());
        BackgroundJob job = new BackgroundJob();
        String jobId = UUID.randomUUID().toString();

        job.setName("JOB-" + Instant.now().getEpochSecond() + "-" + jobId);
        job.setDocstatus(0);
        job.setStatus(JOB_STATUS_QUEUED);
        job.setJobClass(beanName);
        job.setMethodName(methodName);
        job.setProgress(0);
        job.setQueueName(options.queue());
        if (options.timeout() != null) job.getData().put(TIMEOUT_MILLIS, options.timeout().toMillis());
        job.setLabel(options.label());
        job.getData().put(REFERENCE_TYPE, options.referenceType());
        job.getData().put(REFERENCE_NAME, options.referenceName());
        job.setLane(options.lane());

        job.setArgumentsJson(args != null ? json.writeBounded(args, JobContext.MAX_JSON_BYTES) : null);

        jobService.save(job);
        // The worker here starts it as soon as it is committed; other servers find it at their next check.
        context.publishEvent(new JobQueuedEvent(job.getName()));
        return job.getName();
    }

    /** Trusted server API; callers exposing this to users must enforce BackgroundJob read/scopes. */
    /**
     * The job's method as work to run now, on the caller's thread, for {@code Baobab.async().job(...)}; null when it
     * takes a {@code JobContext}, which only a queued job has. Checks the same handler and argument size as
     * {@link #enqueue}.
     */
    public Runnable inMemory(String beanName, String methodName, Map<String, Object> args) {
        var method = JobMethods.find(context, beanName, methodName);
        if (method.getParameterCount() == 1 && method.getParameterTypes()[0] == JobContext.class) return null;
        Map<String, Object> copy = args == null ? Map.of() : new LinkedHashMap<>(args);
        json.writeBounded(copy, JobContext.MAX_JSON_BYTES);
        Object bean = context.getBean(beanName);
        return () -> {
            try {
                if (method.getParameterCount() == 0) method.invoke(bean);
                else method.invoke(bean, copy);
            } catch (InvocationTargetException failed) {
                if (failed.getCause() instanceof RuntimeException runtime) throw runtime;
                throw new BaobabJobException(BaobabJobException.Reason.EXECUTION_FAILED,
                        beanName + "." + methodName + " failed: " + failed.getCause().getMessage(), failed.getCause());
            } catch (IllegalAccessException refused) {
                throw new BaobabJobException(BaobabJobException.Reason.INVALID_HANDLER,
                        beanName + "." + methodName + " can't be called", refused);
            }
        };
    }

    public Optional<BackgroundJob> find(String name) { return jobService.getDocument(Resources.BACKGROUND_JOB, name); }

    public Optional<JobResult> result(String name) {
        return find(name).filter(job -> JOB_STATUS_COMPLETED.equals(job.getStatus())).map(job -> job.getData().get(RESULT_JSON))
                .map(value -> json.read(value.toString(), JobResult.class));
    }
}
