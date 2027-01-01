package com.baobab.core.job;

import com.baobab.core.exception.BaobabValidationException;
import java.time.Duration;
import lombok.Builder;

/**
 * Optional submission metadata. A returned job ID stays unique even when labels repeat.
 * <p>{@code lane}: jobs in one queue take turns by lane, one running at a time per lane, so one person's thousand jobs
 * don't hold up everyone else's. By default the lane is the person who queued it. Give independent work its own lane
 * (for example one per record being processed) so it can run side by side within the queue's workers.
 */
@Builder
public record JobOptions(String label, JobWorkload workload, String queue, Duration timeout,
                         String referenceType, String referenceName, String lane) {
    public JobOptions {
        workload = workload == null ? JobWorkload.NORMAL : workload;
        queue = queue == null ? workload.queueName() : JobQueues.validateName(queue);
        if (timeout != null) {
            try { if (timeout.isNegative() || timeout.toMillis() < 1) throw new BaobabValidationException("Job timeout must be at least one millisecond"); }
            catch (ArithmeticException error) { throw new BaobabValidationException("Job timeout is too large to represent in milliseconds", error); }
        }
        if (label != null && (label.isBlank() || label.length() > 140)) throw new BaobabValidationException("Job label must contain 1–140 characters");
        if ((referenceType == null) != (referenceName == null)) throw new BaobabValidationException("A job reference needs both document type and record name");
        if (lane != null && (lane.isBlank() || lane.length() > 200)) throw new BaobabValidationException("A job lane needs 1–200 characters");
        if (referenceType != null && (referenceType.isBlank() || referenceType.length() > 140 || referenceName.isBlank() || referenceName.length() > 255)) throw new BaobabValidationException("Invalid job reference");
    }
    public JobOptions(String label, JobWorkload workload, String queue, Duration timeout, String referenceType, String referenceName) {
        this(label, workload, queue, timeout, referenceType, referenceName, null);
    }
    public static JobOptions defaults() { return new JobOptions(null, JobWorkload.NORMAL, null, null, null, null, null); }
}
