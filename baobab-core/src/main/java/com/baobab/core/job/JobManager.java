package com.baobab.core.job;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.exception.BaobabPersistenceException;
import com.fasterxml.jackson.databind.ObjectMapper;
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

    private final ObjectMapper objectMapper;
    private final BackgroundJobService jobService;

    public String enqueue(String beanName, String methodName, Map<String, Object> args) {
        BackgroundJob job = new BackgroundJob();
        String jobId = UUID.randomUUID().toString();

        job.setName("JOB-" + Instant.now().getEpochSecond() + "-" + jobId.substring(0, 4));
        job.setDocstatus(0);
        job.setStatus("Queued");
        job.setJobClass(beanName);
        job.setMethodName(methodName);
        job.setProgress(0);

        try {
            job.setArgumentsJson(args != null ? objectMapper.writeValueAsString(args) : null);
        } catch (Exception e) {
            throw new BaobabPersistenceException("Failed to serialize job arguments", e);
        }

        jobService.save(job);
        return job.getName();
    }
}
