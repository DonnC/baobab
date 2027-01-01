package com.baobab.core.bot;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.baobab.core.utils.BaobabJsonUtils;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A run as its starter or a waiting parent sees it. After {@link BotRun#startAndWait}, {@code timedOut} is true when the
 * wait ended before the run finished; the run itself carries on unless stopped.
 */
public record BotRunView(String id, String bot, BotRunState state, @Nullable String reason,
                         @JsonProperty("reference_type") @Nullable String referenceType,
                         @JsonProperty("reference_name") @Nullable String referenceName,
                         @JsonProperty("parent_run") @Nullable String parentRun,
                         Map<String, Object> input, Map<String, Object> result,
                         @Nullable Instant started, @Nullable Instant finished,
                         @JsonProperty("timed_out") boolean timedOut) {

    /** Finished as Done. */
    @JsonIgnore
    public boolean isDone() {
        return state == BotRunState.DONE;
    }

    /** Ended without finishing its work: failed, stopped, needs checking, or never started. */
    @JsonIgnore
    public boolean isProblem() {
        return state == BotRunState.FAILED || state == BotRunState.STOPPED || state == BotRunState.NEEDS_CHECKING
                || state == BotRunState.NOT_STARTED;
    }

    /** A result value as {@code type}, or null. */
    public <T> @Nullable T result(String key, Class<T> type) {
        return BaobabJsonUtils.convert(result.get(key), type);
    }

    public BotRunView withTimedOut() {
        return new BotRunView(id, bot, state, reason, referenceType, referenceName, parentRun, input, result, started, finished, true);
    }
}
