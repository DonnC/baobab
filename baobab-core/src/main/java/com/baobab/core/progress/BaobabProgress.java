package com.baobab.core.progress;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.utils.BaobabJsonUtils;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The live progress of one piece of work, such as an import, a report or a backup: kept in the shared store, so any
 * server can read it, and sent over WebSocket to the person it belongs to as it moves. Made by
 * {@code Baobab.progress(key)}; use one object for the whole run. Updates are thinned out: a new percent, a new
 * message or a finish is kept at once, anything else at most once a second, so a loop over a million rows can call
 * {@link #add} on every row.
 */
@Slf4j
public final class BaobabProgress {
    /** Where the person it belongs to receives updates: {@code /user/queue/progress}. */
    public static final String DESTINATION = "/queue/progress";
    public static final String CATEGORY = "progress";
    static final String KIND = "progress";
    private static final Duration KEPT = Duration.ofDays(1);
    private static final long QUIET_MILLIS = 1_000;
    private static final int MAX_MESSAGE = 500;

    private final BaobabSharedStore store;
    private final RealtimeService realtime;
    private final Clock clock;
    private final String key;
    private final String storedKey;
    private String owner;
    private ProgressState.State state = ProgressState.State.RUNNING;
    private long done;
    private long total = -1;
    private String message = "";
    private long writtenAt;
    private int writtenPercent = Integer.MIN_VALUE;
    private String writtenMessage;

    BaobabProgress(BaobabSharedStore store, RealtimeService realtime, Clock clock, String key) {
        if (!validKey(key)) throw new BaobabValidationException("A progress key is 1 to 200 letters, digits and : . _ -, such as import:42.");
        this.store = store;
        this.realtime = realtime;
        this.clock = clock;
        this.key = key;
        this.storedKey = storedKey(key);
        this.owner = TenantContext.current().map(execution -> execution.userId()).orElse(null);
    }

    static boolean validKey(String key) {
        return key != null && key.matches("[A-Za-z0-9:._-]{1,200}");
    }

    static String storedKey(String key) {
        String scope = TenantContext.current().map(execution -> execution.tenantId()).orElse(SharedKeys.SITE);
        return SharedKeys.of(scope == null ? SharedKeys.SITE : scope, KIND, "work", key);
    }

    /** Shows the progress to this person instead of whoever started it, such as the person who asked for a job. */
    public BaobabProgress shownTo(String userId) {
        this.owner = userId;
        return this;
    }

    /** Starts (or starts again) with {@code total} items; -1 when the total is not known. */
    public BaobabProgress start(long total, String message) {
        this.state = ProgressState.State.RUNNING;
        this.done = 0;
        this.total = total < 0 ? -1 : total;
        this.message = clip(message);
        write(true);
        return this;
    }

    /**
     * Where the work stands, in one step: for a resumable job that comes back for each slice of its work and knows its
     * totals afresh each time. Writes are thinned as for {@link #set(long)}.
     */
    public BaobabProgress at(long done, long total, String message) {
        this.state = ProgressState.State.RUNNING;
        this.done = Math.max(0, done);
        this.total = total < 0 ? -1 : total;
        this.message = clip(message);
        write(false);
        return this;
    }

    /** {@code by} more items done. */
    public BaobabProgress add(long by) {
        this.done = Math.max(0, done + by);
        write(false);
        return this;
    }

    /** This many items done so far. */
    public BaobabProgress set(long done) {
        this.done = Math.max(0, done);
        write(false);
        return this;
    }

    /** A new line to show, such as "Checking rows". */
    public BaobabProgress say(String message) {
        this.message = clip(message);
        write(false);
        return this;
    }

    /** Finished well. */
    public void finish(String message) {
        this.state = ProgressState.State.DONE;
        if (total >= 0) this.done = Math.max(done, total);
        this.message = clip(message);
        write(true);
    }

    /** Stopped by a problem; {@code message} says what, in words the person can act on. */
    public void fail(String message) {
        this.state = ProgressState.State.FAILED;
        this.message = clip(message);
        write(true);
    }

    /** The state as the shared store has it, from any server. */
    public Optional<ProgressState> read() {
        return read(store, storedKey);
    }

    static Optional<ProgressState> read(BaobabSharedStore store, String storedKey) {
        String json = store.get(storedKey);
        if (json == null) return Optional.empty();
        try {
            return Optional.of(BaobabJsonUtils.fromJson(json, ProgressState.class));
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    private int percent() {
        if (state == ProgressState.State.DONE) return 100;
        if (total <= 0) return total == 0 ? 100 : -1;
        return (int) Math.min(100, done * 100 / total);
    }

    private void write(boolean always) {
        long now = clock.millis();
        int percent = percent();
        if (!always && percent == writtenPercent && message.equals(writtenMessage) && now - writtenAt < QUIET_MILLIS) return;
        ProgressState current = new ProgressState(key, state, done, total, percent, message, owner, Instant.ofEpochMilli(now));
        try {
            store.set(storedKey, BaobabJsonUtils.toJson(current), KEPT);
        } catch (RuntimeException unavailable) {
            // Progress is a courtesy; the work goes on.
            log.warn("Progress not kept; failureType={}", unavailable.getClass().getSimpleName());
        }
        writtenAt = now;
        writtenPercent = percent;
        writtenMessage = message;
        send(current);
    }

    private void send(ProgressState current) {
        if (realtime == null || owner == null || owner.isBlank()) return;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("key", key);
        payload.put("state", current.state().name());
        payload.put("done", current.done());
        payload.put("total", current.total());
        payload.put("percent", current.percent());
        payload.put("message", current.message());
        try {
            realtime.publish(RealtimeDispatchRequest.builder().userId(owner).destination(DESTINATION).category(CATEGORY)
                    .payload(payload).build());
        } catch (RuntimeException failure) {
            log.warn("Progress not sent; failureType={}", failure.getClass().getSimpleName());
        }
    }

    private static String clip(String message) {
        if (message == null) return "";
        return message.length() > MAX_MESSAGE ? message.substring(0, MAX_MESSAGE) : message;
    }
}
