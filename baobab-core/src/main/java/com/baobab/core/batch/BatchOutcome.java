package com.baobab.core.batch;

/**
 * What a handler did with one page: items done, failed and skipped. The batch adds them up, so its result says
 * exactly how many of all the items were done, never a guess. A handler that returns nothing counts every item done.
 */
public record BatchOutcome(int done, int failed, int skipped) {
    public BatchOutcome {
        if (done < 0 || failed < 0 || skipped < 0) throw new IllegalArgumentException("Counts cannot be negative.");
    }

    public static BatchOutcome done(int done) {
        return new BatchOutcome(done, 0, 0);
    }

    public static BatchOutcome of(int done, int failed, int skipped) {
        return new BatchOutcome(done, failed, skipped);
    }
}
