package com.baobab.server.ai;

/** Ends an answer before its next step: the person stopped it, went away, or it ran past its time limit. */
final class AiStopped extends RuntimeException {
    final boolean timeLimit;

    AiStopped(boolean timeLimit) {
        super(null, null, false, false);
        this.timeLimit = timeLimit;
    }
}
