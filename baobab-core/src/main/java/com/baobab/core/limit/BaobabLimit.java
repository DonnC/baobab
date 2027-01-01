package com.baobab.core.limit;

import com.baobab.core.exception.BaobabLimitReachedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One named limit, counted on every server of the site (Redis) and kept apart for each workspace. Get one from
 * {@link BaobabLimits}. What is counted is a subject you name: a person, an API key, an address, a customer.
 *
 * <pre>{@code
 * BaobabLimit quotes = Baobab.limits().rate("billing.quote", 20, Duration.ofMinutes(1));
 * quotes.require(customerId);                 // refuses with 429 (BB-19) and Retry-After when used up
 * LimitResult result = quotes.hit(customerId); // or decide yourself
 * if (!result.allowed()) return later(result.retryAfter());
 * }</pre>
 *
 * <p>Subjects are hashed before they reach the store, so a key never holds an email or an address. A refused hit is
 * not counted.
 */
public final class BaobabLimit {

    /** How a limit counts. */
    public enum Kind {
        /** A sliding window: at most {@code max} in any {@code window}, without the doubled burst at window edges. */
        RATE,
        /** Counted from the first attempt; once used up, refused until {@code window} after that first attempt. */
        ATTEMPTS
    }

    private static final String KIND = "limit";
    private static final long MAX_ALLOWED = 1_000_000_000L;

    private final BaobabSharedStore store;
    private final Clock clock;
    private final String name;
    private final Kind kind;
    private final long max;
    private final Duration window;
    private final @Nullable String fixedScope;

    BaobabLimit(BaobabSharedStore store, Clock clock, String name, Kind kind, long max, Duration window, @Nullable String fixedScope) {
        this.store = store;
        this.clock = clock;
        this.name = SharedKeys.checked(name, "limit name");
        if (max < 1 || max > MAX_ALLOWED) throw new BaobabValidationException("A limit allows between 1 and " + MAX_ALLOWED + ".");
        if (window == null || window.toMillis() < 1 || window.compareTo(Duration.ofDays(7)) > 0) {
            throw new BaobabValidationException("A limit's window is between one millisecond and seven days.");
        }
        this.kind = kind;
        this.max = max;
        this.window = window;
        this.fixedScope = fixedScope;
    }

    /** The same limit counted once for the whole site, whatever the workspace. */
    public BaobabLimit siteWide() {
        return new BaobabLimit(store, clock, name, kind, max, window, SharedKeys.SITE);
    }

    /** The same limit allowing another number in its window, such as a workspace's own lower limit. */
    public BaobabLimit allowing(long otherMax) {
        return new BaobabLimit(store, clock, name, kind, otherMax, window, fixedScope);
    }

    public LimitResult hit(String subject) {
        return hit(subject, 1);
    }

    /** Counts {@code cost} for {@code subject}, such as the rows of an import, unless that passes the limit. */
    public LimitResult hit(String subject, long cost) {
        if (cost < 1 || cost > max) throw new BaobabValidationException("A hit costs between 1 and the limit, " + max + ".");
        String key = key(subject);
        return kind == Kind.RATE ? rate(key, cost) : attempts(key, cost);
    }

    /** Counts one hit for the person signed in, or refuses it with 429. */
    public LimitResult requireForCurrentUser() {
        String user = TenantContext.current().map(execution -> execution.userId()).orElse(null);
        if (user == null || user.isBlank()) throw new BaobabValidationException("A limit per person needs a signed-in person.");
        return require(user);
    }

    /** Counts one hit, or refuses it with {@link BaobabLimitReachedException} (HTTP 429 with Retry-After). */
    public LimitResult require(String subject) {
        LimitResult result = hit(subject);
        if (!result.allowed()) throw new BaobabLimitReachedException(name, result);
        return result;
    }

    /** True while {@code subject} has nothing left, without counting. */
    public boolean reached(String subject) {
        return peek(subject).remaining() == 0;
    }

    /** Where {@code subject} stands, without counting. */
    public LimitResult peek(String subject) {
        String key = key(subject);
        if (kind == Kind.ATTEMPTS) {
            long[] state = store.attemptPeek(key);
            long left = Math.max(0, max - state[0]);
            Duration reset = Duration.ofMillis(state[1]);
            return new LimitResult(left > 0, max, left, left > 0 ? Duration.ZERO : reset, reset);
        }
        Window now = currentWindow();
        var counts = store.getAll(List.of(now.current(key), now.previous(key)));
        long current = number(counts.get(0));
        long previous = number(counts.get(1));
        long used = (long) Math.ceil(previous * now.previousWeight() + current);
        long left = Math.max(0, max - used);
        return new LimitResult(left > 0, max, left, left > 0 ? Duration.ZERO : wait(now, current, previous, 1), now.untilEmpty(current));
    }

    /** Forgets what {@code subject} used, such as after a successful sign-in. */
    public void reset(String subject) {
        String key = key(subject);
        if (kind == Kind.ATTEMPTS) {
            store.delete(key);
            return;
        }
        Window now = currentWindow();
        store.delete(now.current(key));
        store.delete(now.previous(key));
    }

    public String name() {
        return name;
    }

    public long max() {
        return max;
    }

    public Duration window() {
        return window;
    }

    private LimitResult attempts(String key, long cost) {
        long[] result = store.attemptHit(key, max, cost, window);
        boolean allowed = result[0] == 1;
        Duration reset = Duration.ofMillis(result[2]);
        long left = Math.max(0, max - result[1]);
        return new LimitResult(allowed, max, left, allowed ? Duration.ZERO : reset, reset);
    }

    private LimitResult rate(String key, long cost) {
        Window now = currentWindow();
        long[] result = store.rateHit(now.current(key), now.previous(key), max, cost, now.previousWeight(),
                window.multipliedBy(2));
        boolean allowed = result[0] == 1;
        long current = result[1];
        long previous = result[2];
        long used = (long) Math.ceil(previous * now.previousWeight() + current);
        return new LimitResult(allowed, max, Math.max(0, max - used), allowed ? Duration.ZERO : wait(now, current, previous, cost),
                now.untilEmpty(current));
    }

    /** How long until {@code previous × weight + current + cost} fits, as the previous window's share shrinks. */
    private Duration wait(Window now, long current, long previous, long cost) {
        long room = max - current - cost;
        if (previous == 0 || room < 0) return Duration.ofMillis(now.untilNext());
        double weightNeeded = (double) room / previous;      // the previous window's share must fall to this
        double fractionNeeded = 1 - weightNeeded;             // so this much of the current window must pass
        long at = (long) Math.ceil(fractionNeeded * window.toMillis());
        return Duration.ofMillis(Math.max(1, at - now.elapsed()));
    }

    private Window currentWindow() {
        long size = window.toMillis();
        long now = clock.millis();
        return new Window(Math.floorDiv(now, size), Math.floorMod(now, size), size);
    }

    private record Window(long index, long elapsed, long size) {
        String current(String key) {
            return key + ':' + index;
        }

        String previous(String key) {
            return key + ':' + (index - 1);
        }

        double previousWeight() {
            return 1 - (double) elapsed / size;
        }

        long untilNext() {
            return Math.max(1, size - elapsed);
        }

        Duration untilEmpty(long current) {
            return Duration.ofMillis(current > 0 ? untilNext() + size : untilNext());
        }
    }

    private String key(String subject) {
        if (subject == null || subject.isBlank()) throw new BaobabValidationException("Name what the limit counts.");
        return SharedKeys.of(scope(), KIND, name, digest(subject));
    }

    private String scope() {
        if (fixedScope != null) return fixedScope;
        return TenantContext.current().map(execution -> execution.tenantId()).orElse(SharedKeys.SITE);
    }

    private static long number(@Nullable String value) {
        return value == null ? 0 : Long.parseLong(value);
    }

    private static String digest(String subject) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(subject.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
