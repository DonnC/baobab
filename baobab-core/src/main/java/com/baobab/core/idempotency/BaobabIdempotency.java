package com.baobab.core.idempotency;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.shared.SharedLimits;
import com.baobab.core.utils.BaobabJsonUtils;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Work that must not be done twice when a caller retries, such as charging a card or creating an order after a
 * timeout. The first call runs and its answer is kept for the period; a repeat with the same key gets that answer
 * without running again, on any server of the site. A repeat that comes while the first still runs waits for it.
 * When the work fails nothing is kept, so a retry runs it again.
 *
 * <pre>{@code
 * Charge charge = Baobab.idempotent("billing.charge", Duration.ofHours(24))
 *         .run(paymentId, Charge.class, () -> gateway.charge(paymentId, amount));
 * }</pre>
 *
 * <p>Kept apart for each workspace. REST callers get the same with an {@code Idempotency-Key} header.
 */
public final class BaobabIdempotency {

    private static final String KIND = "once";
    private static final Duration RUNNING_LEASE = Duration.ofMinutes(5);
    private static final long WAIT_STEP_MILLIS = 50;

    /** What a claim found. */
    public enum Outcome {
        /** Nobody did this yet: do it, then {@link #complete} or {@link #abandon}. */
        FIRST,
        /** It was done: {@link Claim#answer()} holds what it returned. */
        DONE,
        /** It is being done now, by another call. */
        RUNNING,
        /** The key was used before for a different request. */
        DIFFERENT_REQUEST
    }

    /** A claim on a key: what was found, and for {@link Outcome#FIRST} the token to finish with. */
    public record Claim(Outcome outcome, @Nullable String token, @Nullable String answer) {
    }

    private record Entry(String state, String fingerprint, @Nullable String token, @Nullable String answer) {
    }

    private final BaobabSharedStore store;
    private final SharedLimits limits;
    private final String name;
    private final Duration kept;
    private final Duration wait;

    public BaobabIdempotency(BaobabSharedStore store, SharedLimits limits, String name, Duration kept, Duration wait) {
        this.store = store;
        this.limits = limits;
        this.name = SharedKeys.checked(name, "name");
        this.kept = limits.ttl(kept);
        this.wait = wait;
    }

    /** The same, waiting at most {@code wait} for a first call still running before refusing with 409. */
    public BaobabIdempotency waitingAtMost(Duration wait) {
        return new BaobabIdempotency(store, limits, name, kept, wait);
    }

    /**
     * Runs {@code work} once for {@code key}; a repeat returns the kept answer. The answer is kept as JSON, so it must
     * be a type {@code BaobabJsonUtils} reads back.
     */
    public <T> T run(String key, Class<T> type, Supplier<T> work) {
        long until = System.nanoTime() + wait.toNanos();
        while (true) {
            Claim claim = claim(key, "");
            switch (claim.outcome()) {
                case DONE -> {
                    return BaobabJsonUtils.fromJson(claim.answer(), type);
                }
                case FIRST -> {
                    T answer;
                    try {
                        answer = work.get();
                    } catch (RuntimeException | Error failure) {
                        abandon(key, claim.token());
                        throw failure;
                    }
                    complete(key, claim.token(), BaobabJsonUtils.toJson(answer));
                    return answer;
                }
                case RUNNING -> {
                    if (System.nanoTime() > until) throw stillRunning();
                    pause();
                }
                default -> throw BaobabErrors.KEY_REUSED.failure("This key was used for different work.");
            }
        }
    }

    /**
     * Claims {@code key} for a request with this fingerprint (a digest of what was asked), in one step. For callers
     * that keep the answer themselves, such as the REST filter.
     */
    public Claim claim(String key, String fingerprint) {
        String full = key(key);
        String token = UUID.randomUUID().toString();
        String running = BaobabJsonUtils.toJson(new Entry("running", fingerprint, token, null));
        if (store.setIfAbsent(full, running, RUNNING_LEASE)) return new Claim(Outcome.FIRST, token, null);
        String found = store.get(full);
        if (found == null) return claim(key, fingerprint);   // it ended between the two steps
        Entry entry = BaobabJsonUtils.tryFromJson(found, Entry.class).orElse(null);
        if (entry == null) return new Claim(Outcome.RUNNING, null, null);
        if (!entry.fingerprint().equals(fingerprint)) return new Claim(Outcome.DIFFERENT_REQUEST, null, null);
        return "done".equals(entry.state()) ? new Claim(Outcome.DONE, null, entry.answer()) : new Claim(Outcome.RUNNING, null, null);
    }

    /**
     * Keeps {@code answer} for the period, if the claim is still this caller's. An answer larger than the shared
     * store allows is not kept, so a repeat runs again; false then.
     */
    public boolean complete(String key, @Nullable String token, String answer) {
        String full = key(key);
        String found = store.get(full);
        Entry entry = found == null ? null : BaobabJsonUtils.tryFromJson(found, Entry.class).orElse(null);
        if (entry == null || token == null || !token.equals(entry.token())) return false;
        String done = BaobabJsonUtils.toJson(new Entry("done", entry.fingerprint(), null, answer));
        if (done.length() > limits.maxValueChars()) {
            store.deleteIfEquals(full, found);
            return false;
        }
        store.set(full, done, kept);
        return true;
    }

    /** Gives up a claim, such as when the work failed, so a retry runs it again. */
    public void abandon(String key, @Nullable String token) {
        String full = key(key);
        String found = store.get(full);
        Entry entry = found == null ? null : BaobabJsonUtils.tryFromJson(found, Entry.class).orElse(null);
        if (entry != null && token != null && token.equals(entry.token())) store.deleteIfEquals(full, found);
    }

    public static RuntimeException stillRunning() {
        return BaobabErrors.STILL_RUNNING.failure("The same request is still being handled. Wait a moment and try again.");
    }

    private String key(String key) {
        if (key == null || key.isBlank() || key.length() > 255) {
            throw new BaobabValidationException("An idempotency key has between 1 and 255 characters.");
        }
        String scope = TenantContext.current().map(execution -> execution.tenantId()).orElse(SharedKeys.SITE);
        return SharedKeys.of(scope, KIND, name, digest(key));
    }

    public static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void pause() {
        try {
            Thread.sleep(WAIT_STEP_MILLIS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw stillRunning();
        }
    }
}
