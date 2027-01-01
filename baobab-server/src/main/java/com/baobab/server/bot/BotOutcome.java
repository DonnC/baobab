package com.baobab.server.bot;

import com.baobab.core.bot.BotRunState;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * How a visit ended: the state the run moves to, why, and, for a parked run, what it waits for and when it is looked at
 * again. {@code error} is kept for the Exception Log.
 */
record BotOutcome(BotRunState state, @Nullable String reason, @Nullable String waitingFor, @Nullable Instant wakeAt,
                  Map<String, Object> result, @Nullable Throwable error, boolean tryLater) {

    static BotOutcome done(Map<String, Object> result) {
        return new BotOutcome(BotRunState.DONE, null, null, null, result, null, false);
    }

    static BotOutcome parked(String reason, String waitingFor, @Nullable Instant wakeAt) {
        return new BotOutcome(BotRunState.WAITING, reason, waitingFor, wakeAt, Map.of(), null, false);
    }

    static BotOutcome queued(String reason, String waitingFor, @Nullable Instant wakeAt) {
        return new BotOutcome(BotRunState.QUEUED, reason, waitingFor, wakeAt, Map.of(), null, false);
    }

    static BotOutcome tryLater(String reason, Instant wakeAt) {
        return new BotOutcome(BotRunState.WAITING, reason, "try-later", wakeAt, Map.of(), null, true);
    }

    static BotOutcome needsChecking(String reason, @Nullable Throwable error) {
        return new BotOutcome(BotRunState.NEEDS_CHECKING, reason, null, null, Map.of(), error, false);
    }

    static BotOutcome failed(String reason, @Nullable Throwable error) {
        return new BotOutcome(BotRunState.FAILED, reason, null, null, Map.of(), error, false);
    }

    static BotOutcome of(BotRunState state, String reason) {
        return new BotOutcome(state, reason, null, null, Map.of(), null, false);
    }

    /** Ends a visit from inside the bot's code: thrown by waits, holds, stop and pause, caught by the visit. */
    static final class End extends RuntimeException {
        private final BotOutcome outcome;

        End(BotOutcome outcome) {
            super(outcome.reason(), null, false, false);
            this.outcome = outcome;
        }

        BotOutcome outcome() {
            return outcome;
        }
    }
}
