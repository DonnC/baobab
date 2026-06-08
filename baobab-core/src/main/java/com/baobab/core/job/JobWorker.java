package com.baobab.core.job;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.utils.BaobabConstants;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class JobWorker {

    private final BackgroundJobService jobService;
    private final ApplicationContext context;
    private final ObjectMapper objectMapper;

    /**
     * Polling mechanism to execute asynchronous jobs.
     * In a multi-node environment, this should incorporate database-level row
     * locking (SKIP LOCKED)
     * to prevent concurrent execution.
     */
    @Scheduled(fixedDelayString = "${baobab.jobs.poll-interval:5000}")
    public void executeQueuedJobs() {
        try {
            // Find one Queued job
            List<GenericDocument> queued = jobService.getList(
                    BaobabConstants.Resources.BACKGROUND_JOB,
                    List.of(new FilterCriterion(
                            BaobabConstants.JobFields.STATUS,
                            SqlFilterOperator.EQ,
                            BaobabConstants.JOB_STATUS_QUEUED)),
                    1,
                    0);

            if (queued.isEmpty()) {
                return;
            }

            GenericDocument job = queued.get(0);

            // Mark as Running
            job.getData().put(BaobabConstants.JobFields.STATUS, BaobabConstants.JOB_STATUS_RUNNING);
            jobService.save(job);

            try {
                String beanName = (String) job.getData().get(BaobabConstants.JobFields.JOB_CLASS);
                String methodName = (String) job.getData().get(BaobabConstants.JobFields.METHOD_NAME);
                String argsJson = (String) job.getData().get(BaobabConstants.JobFields.ARGUMENTS_JSON);

                Object bean = context.getBean(beanName);
                Method method = findMethod(bean, methodName);

                if (argsJson != null && !argsJson.isBlank()) {
                    Map<String, Object> args = objectMapper.readValue(argsJson, new TypeReference<>() {
                    });
                    method.invoke(bean, args);
                } else {
                    method.invoke(bean);
                }

                job.getData().put(BaobabConstants.JobFields.STATUS, BaobabConstants.JOB_STATUS_COMPLETED);
                job.getData().put(BaobabConstants.JobFields.PROGRESS, 100);
            } catch (Exception e) {
                log.error("Background Job Failed: {}", job.getName(), e);
                job.getData().put(BaobabConstants.JobFields.STATUS, BaobabConstants.JOB_STATUS_FAILED);
                job.getData().put(BaobabConstants.JobFields.ERROR_LOG, extractStackTrace(e));
            } finally {
                jobService.save(job);
            }

        } catch (Exception e) {
            if (e instanceof BaobabNotFoundException
                    && e.getMessage() != null
                    && (e.getMessage().contains(BaobabConstants.Resources.BACKGROUND_JOB)
                            || e.getMessage().contains(GenericDocument.class.getSimpleName()))) {
                log.debug("BackgroundJob metadata is not loaded yet; skipping this poll cycle.");
                return;
            }
            if (e instanceof BaobabConfigurationException
                    && e.getMessage() != null
                    && e.getMessage().contains("Missing JDBC support")) {
                log.debug("Background job polling skipped because JDBC persistence is not configured in this context.");
                return;
            }
            log.error("Job worker loop failed", e);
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
