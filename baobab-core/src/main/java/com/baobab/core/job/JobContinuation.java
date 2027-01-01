package com.baobab.core.job;

import com.baobab.core.exception.BaobabValidationException;
import java.util.Map;

/** A resumable job yields after bounded work, preserving its normal Background Job record. */
public record JobContinuation(boolean complete, int progress, Map<String, Object> nextArguments) {
    public JobContinuation {
        if (progress < 0 || progress > 100) throw new BaobabValidationException("Progress must be 0–100");
        nextArguments = nextArguments == null ? null : Map.copyOf(nextArguments);
    }
    public static JobContinuation again(int progress) { return new JobContinuation(false, progress, null); }
    public static JobContinuation done() { return new JobContinuation(true, 100, null); }
}
