package com.baobab.core.job;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUpgradeMaintenance;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import java.nio.file.Path;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
@Slf4j
public class JobWorker {

    private final BackgroundJobService jobService;
    private final ApplicationContext context;
    private final ObjectMapper objectMapper;
    @Value("${baobab.bootstrap.workspaceRoot:}")
    private String workspaceRoot = "";
    @Value("${baobab.scheduling.enabled:true}")
    private boolean schedulingEnabled = true;

    /**
     * Polling mechanism to execute asynchronous jobs.
     * In a multi-node environment, this should incorporate database-level row
     * locking (SKIP LOCKED)
     * to prevent concurrent execution.
     */
    @Scheduled(
            fixedDelayString = "${baobab.jobs.poll-interval:5000}",
            initialDelayString = "${baobab.jobs.initial-delay:5000}")
    public void executeQueuedJobs() {
        if (!schedulingEnabled || BaobabUpgradeMaintenance.isActive(Path.of(workspaceRoot))) {
            return;
        }
        try {
            List<BackgroundJob> queued = jobService.getQueuedJobsPrivileged(1);

            if (queued.isEmpty()) {
                return;
            }

            BackgroundJob job = queued.get(0);
            executeWithinJobTenant(job, () -> processJob(job));

        } catch (Exception e) {
            if (e instanceof BaobabNotFoundException
                    && e.getMessage() != null
                    && (e.getMessage().contains(BaobabConstants.Resources.BACKGROUND_JOB)
                            || e.getMessage().contains(BackgroundJob.class.getSimpleName()))) {
                log.debug("BackgroundJob metadata is not loaded yet; skipping this poll cycle.");
                return;
            }
            if (e instanceof BaobabConfigurationException
                    && e.getMessage() != null
                    && e.getMessage().contains("Missing JDBC support")) {
                log.debug("Background job polling skipped because JDBC persistence is not configured in this context.");
                return;
            }
            if (isBackgroundJobSchemaNotReady(e)) {
                log.debug("Background job polling skipped because the BackgroundJob schema is still being prepared.");
                return;
            }
            log.error("Job worker loop failed", e);
        }
    }

    private boolean isBackgroundJobSchemaNotReady(Exception exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof BadSqlGrammarException badSqlGrammarException) {
                String sql = badSqlGrammarException.getSql();
                String message = badSqlGrammarException.getMostSpecificCause() == null
                        ? badSqlGrammarException.getMessage()
                        : badSqlGrammarException.getMostSpecificCause().getMessage();
                if (referencesBackgroundJobSchema(sql) && indicatesMissingSchemaObject(message)) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean referencesBackgroundJobSchema(String sql) {
        return sql != null && sql.toLowerCase().contains("tabbackgroundjob");
    }

    private boolean indicatesMissingSchemaObject(String message) {
        if (message == null) {
            return false;
        }
        String normalized = message.toLowerCase();
        return (normalized.contains("table") || normalized.contains("column"))
                && normalized.contains("not found");
    }

    private void processJob(BackgroundJob job) {
        job.setStatus(BaobabConstants.JOB_STATUS_RUNNING);
        jobService.save(job);

        try {
            String beanName = job.getJobClass();
            String methodName = job.getMethodName();
            String argsJson = job.getArgumentsJson();

            Object bean = context.getBean(beanName);
            Method method = findMethod(bean, methodName);

            if (argsJson != null && !argsJson.isBlank()) {
                Map<String, Object> args = objectMapper.readValue(argsJson, new TypeReference<>() {
                });
                method.invoke(bean, args);
            } else {
                method.invoke(bean);
            }

            job.setStatus(BaobabConstants.JOB_STATUS_COMPLETED);
            job.setProgress(100);
        } catch (Exception e) {
            // Reflection wraps the job's own exception; record that one, not the wrapper.
            Throwable failure = e instanceof InvocationTargetException invocation && invocation.getCause() != null
                    ? invocation.getCause()
                    : e;
            log.error("Background Job Failed: {}", job.getName(), failure);
            job.setStatus(BaobabConstants.JOB_STATUS_FAILED);
            job.setErrorLog(stackTrace(failure));
            recordFailure(job, failure);
        } finally {
            jobService.save(job);
        }
    }

    private void executeWithinJobTenant(BackgroundJob job, Runnable action) {
        TenantExecution previous = TenantContext.current().orElse(null);
        String tenantId = job.getTenantId() == null || job.getTenantId().isBlank()
                ? BaobabConstants.DEFAULT_TENANT
                : job.getTenantId();
        TenantContext.setCurrent(new TenantExecution(
                tenantId,
                BaobabConstants.DEFAULT_ACTOR,
                Set.of(),
                true));
        try {
            action.run();
        } finally {
            if (previous != null) {
                TenantContext.setCurrent(previous);
            } else {
                TenantContext.clear();
            }
        }
    }

    private Method findMethod(Object bean, String methodName) {
        Class<?> beanClass = ClassUtils.getUserClass(bean);
        for (Method m : beanClass.getMethods()) {
            if (m.getName().equals(methodName) && AnnotatedElementUtils.hasAnnotation(m, BaobabJob.class)) {
                return m;
            }
        }
        throw new IllegalArgumentException("No @BaobabJob method " + methodName + " on " + beanClass.getSimpleName()
                + ". Only methods marked @BaobabJob can run as background jobs.");
    }

    private String stackTrace(Throwable failure) {
        StringWriter writer = new StringWriter();
        failure.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    private void recordFailure(BackgroundJob job, Throwable failure) {
        try {
            BaobabExceptionLogger logger = context.getBeanProvider(BaobabExceptionLogger.class).getIfAvailable();
            if (logger != null) {
                logger.logAsync(BaobabExceptionLogger.ExceptionLogCommand.builder("Background job failed: " + job.getName())
                        .source("job")
                        .referenceDoctype(BaobabConstants.Resources.BACKGROUND_JOB)
                        .referenceId(job.getId())
                        .throwable(failure)
                        .build());
            }
        } catch (Exception loggingFailure) {
            log.warn("Failed to queue ExceptionLog entry for job {}: {}", job.getName(), loggingFailure.getMessage());
        }
    }
}
