package com.baobab.core.job;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUpgradeMaintenance;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import java.nio.file.Path;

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
            log.error("Background Job Failed: {}", job.getName(), e);
            job.setStatus(BaobabConstants.JOB_STATUS_FAILED);
            job.setErrorLog(extractStackTrace(e));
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
        for (Method m : bean.getClass().getMethods()) {
            if (m.getName().equals(methodName)) {
                return m;
            }
        }
        throw new IllegalArgumentException(
                "Method " + methodName + " not found on bean " + bean.getClass().getSimpleName());
    }

    private String extractStackTrace(Exception e) {
        StringBuilder sb = new StringBuilder();
        sb.append(e.toString()).append("\n");
        for (StackTraceElement element : e.getStackTrace()) {
            sb.append("\tat ").append(element.toString()).append("\n");
        }
        return sb.toString();
    }
}
