package com.baobab.core.job;

import static com.baobab.core.utils.BaobabConstants.*;
import static com.baobab.core.utils.BaobabConstants.JobFields.*;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.exception.BaobabJobException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;
import java.time.Duration;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.util.*;

/** Per-invocation context. Metadata commits when the invocation yields; item writes stay app-owned. */
public final class JobContext {
    public static final int MAX_JSON_BYTES = 65536;
    private final BackgroundJob job;
    private final BaobabJsonUtils json;
    private final Map<String,Object> arguments;
    private final JobExecutionBudget budget;
    JobContext(BackgroundJob job, BaobabJsonUtils json, Map<String,Object> arguments, JobExecutionBudget budget) {
        this.job = job; this.json = json;
        this.budget = budget;
        this.arguments = Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
    }
    public String name() { return job.getName(); }
    public String submittedBy() { return job.getOwner(); }
    public String label() { return job.getLabel(); }
    public String queue() { return job.getQueueName(); }
    public String tenant() { return job.getTenantId(); }
    public Map<String,Object> arguments() { return arguments; }
    public void checkActive() { budget.check(); }
    public Optional<Duration> remaining() { return budget.remaining(); }
    public Map<String,Object> checkpoint() {
        Object stored = job.getData().get(CHECKPOINT_JSON);
        if (stored == null) return Map.of();
        try { return json.read(stored.toString(), new TypeReference<>() {}); }
        catch (Exception error) { throw new BaobabJobException(BaobabJobException.Reason.CORRUPT_STATE, "Invalid stored job checkpoint", error); }
    }
    public void checkpoint(Map<String,Object> value) { job.getData().put(CHECKPOINT_JSON, json.writeBounded(value, MAX_JSON_BYTES)); }
    public void progress(int value) {
        if (value < 0 || value > 100) throw new BaobabValidationException("Progress must be 0–100");
        job.setProgress(value);
    }
    public void result(JobResult result) { job.getData().put(RESULT_JSON, json.writeBounded(result, MAX_JSON_BYTES)); }
}
