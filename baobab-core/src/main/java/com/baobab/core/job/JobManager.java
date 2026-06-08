package com.baobab.core.job;

import com.baobab.core.Baobab;
import com.baobab.core.document.GenericDocument;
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
        GenericDocument job = new GenericDocument();
        String jobId = UUID.randomUUID().toString();

        job.setName("JOB-" + Instant.now().getEpochSecond() + "-" + jobId.substring(0, 4));
        job.setDocstatus(0);

        Map<String, Object> data = job.getData();
        data.put("status", "Queued");
        data.put("job_class", beanName);
        data.put("method_name", methodName);
        data.put("progress", 0);

        try {
            data.put("arguments_json", args != null ? objectMapper.writeValueAsString(args) : null);
        } catch (Exception e) {
            throw new BaobabPersistenceException("Failed to serialize job arguments", e);
        }

        jobService.save(job);
        return job.getName();
    }
}
