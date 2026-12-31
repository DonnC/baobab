package com.baobab.core.progress;

import java.time.Instant;

/**
 * Where a piece of work stands. {@code total} is -1 when it is not known; {@code percent} is then -1 too, until it
 * finishes. {@code owner} is the person it is shown to.
 */
public record ProgressState(String key, State state, long done, long total, int percent, String message, String owner,
        Instant updatedAt) {

    public enum State { RUNNING, DONE, FAILED }

    public boolean finished() {
        return state != State.RUNNING;
    }
}
