package com.baobab.core.job;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.security.TenantContext;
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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;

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

    static final int JOBS_PER_POLL = 10;

    /**
     * Runs up to {@link #JOBS_PER_POLL} queued jobs. Each job is claimed with a conditional
     * update first, so instances polling the same database never run the same job twice.
     */
    @Scheduled(
            fixedDelayString = "${baobab.jobs.poll-interval:5000}",
            initialDelayString = "${baobab.jobs.initial-delay:5000}")
    public void executeQueuedJobs() {
        if (!schedulingEnabled || BaobabUpgradeMaintenance.isActive(Path.of(workspaceRoot))) {
            return;
        }
        try {
            for (BackgroundJob job : jobService.getQueuedJobsPrivileged(JOBS_PER_POLL)) {
                executeWithinJobTenant(job, () -> {
                    if (jobService.claim(job)) {
                        processJob(job);
                    }
                });
            }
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
        try {
            Object bean = context.getBean(job.getJobClass());
            Method method = findMethod(bean, job.getMethodName());
            if (method.getParameterCount() == 0) {
                method.invoke(bean);
            } else {
                String argsJson = job.getArgumentsJson();
                Map<String, Object> args = argsJson == null || argsJson.isBlank()
                        ? Map.of()
                        : objectMapper.readValue(argsJson, new TypeReference<>() {
                        });
                method.invoke(bean, args);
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
            job.setErrorLog(BaobabExceptionLogger.stackTraceOf(failure));
            recordFailure(job, failure);
        } finally {
            jobService.save(job);
        }
    }

    private void executeWithinJobTenant(BackgroundJob job, Runnable action) {
        TenantContext.runAs(TenantContext.system(job.getTenantId()), action);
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
