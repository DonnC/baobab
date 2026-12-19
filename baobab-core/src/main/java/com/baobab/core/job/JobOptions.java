package com.baobab.core.job;

import lombok.Builder;

/** Optional submission metadata. A returned job ID stays unique even when labels repeat. */
@Builder
public record JobOptions(String label, JobWorkload workload, String queue, java.time.Duration timeout,
                         String referenceType, String referenceName) {
    public JobOptions {
        workload = workload == null ? JobWorkload.NORMAL : workload;
        queue = queue == null ? workload.queueName() : JobQueues.validateName(queue);
        if (timeout != null) {
            try { if (timeout.isNegative() || timeout.toMillis() < 1) throw new com.baobab.core.exception.BaobabValidationException("Job timeout must be at least one millisecond"); }
            catch (ArithmeticException error) { throw new com.baobab.core.exception.BaobabValidationException("Job timeout is too large to represent in milliseconds", error); }
        }
        if (label != null && (label.isBlank() || label.length() > 140)) throw new com.baobab.core.exception.BaobabValidationException("Job label must contain 1–140 characters");
        if ((referenceType == null) != (referenceName == null)) throw new com.baobab.core.exception.BaobabValidationException("A job reference needs both document type and record name");
        if (referenceType != null && (referenceType.isBlank() || referenceType.length() > 140 || referenceName.isBlank() || referenceName.length() > 255)) throw new com.baobab.core.exception.BaobabValidationException("Invalid job reference");
    }
    public static JobOptions defaults() { return new JobOptions(null, JobWorkload.NORMAL, null, null, null, null); }
}
