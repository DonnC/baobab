package com.baobab.core.job;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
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
            List<GenericDocument> queued = jobService.getList("BackgroundJob",
                    List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "Queued")), 1, 0);

            if (queued.isEmpty()) {
                return;
            }

            GenericDocument job = queued.get(0);

            // Mark as Running
            job.getData().put("status", "Running");
            jobService.save(job);

            try {
                String beanName = (String) job.getData().get("job_class");
                String methodName = (String) job.getData().get("method_name");
                String argsJson = (String) job.getData().get("arguments_json");

                Object bean = context.getBean(beanName);
                Method method = findMethod(bean, methodName);

                if (argsJson != null && !argsJson.isBlank()) {
                    Map<String, Object> args = objectMapper.readValue(argsJson, new TypeReference<>() {
                    });
                    method.invoke(bean, args);
                } else {
                    method.invoke(bean);
                }

                job.getData().put("status", "Completed");
                job.getData().put("progress", 100);
            } catch (Exception e) {
                log.error("Background Job Failed: {}", job.getName(), e);
                job.getData().put("status", "Failed");
                job.getData().put("error_log", extractStackTrace(e));
            } finally {
                jobService.save(job);
            }

        } catch (Exception e) {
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
