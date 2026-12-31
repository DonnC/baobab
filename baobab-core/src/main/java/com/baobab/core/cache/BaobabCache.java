package com.baobab.core.cache;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.shared.SharedLimits;
import com.baobab.core.utils.BaobabJsonUtils;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A named cache every server of the site shares (Redis), kept apart for each workspace. Values are stored as JSON, so
 * cache records, lists and maps of plain values, not live objects. Every value has an expiry.
 *
 * <pre>{@code
 * // Computed once on a miss, even when many requests ask at the same moment; the rest wait for that answer.
 * Rates rates = Baobab.cache("billing.rates").get("USD-ZWG", Rates.class, Duration.ofMinutes(10), this::fetchRates);
 *
 * // One entry per signed-in person.
 * Baobab.cache("task.my-summary").perUser().put("today", summary, Duration.ofMinutes(2));
 *
 * // After a change, drop what is now wrong; clear() drops this workspace's whole cache.
 * Baobab.cache("billing.rates").evict("USD-ZWG");
 * }</pre>
 *
 * <p>Name caches after their app, such as {@code billing.rates}; framework caches start with {@code baobab.}. A value
 * larger than the site's cap is not kept, and an expiry longer than the cap is shortened: both are limits, not errors.
 */
public final class BaobabCache {

    private static final Logger log = LoggerFactory.getLogger(BaobabCache.class);
    private static final String KIND = "cache";
    private static final String FILL = "cache-fill";
    private static final Duration MAX_FILL_LEASE = Duration.ofSeconds(30);
    private static final long WAIT_STEP_MILLIS = 25;
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private final BaobabSharedStore store;
    private final SharedLimits limits;
    private final String name;
    private final @Nullable String fixedScope;
    private final boolean perUser;
    private final CacheCounts counts;

    BaobabCache(BaobabSharedStore store, SharedLimits limits, String name, @Nullable String fixedScope, boolean perUser) {
        this(store, limits, name, fixedScope, perUser, new CacheCounts());
    }

    BaobabCache(BaobabSharedStore store, SharedLimits limits, String name, @Nullable String fixedScope, boolean perUser, CacheCounts counts) {
        this.counts = counts;
        this.store = store;
        this.limits = limits;
        this.name = SharedKeys.checked(name, "cache name");
        this.fixedScope = fixedScope;
        this.perUser = perUser;
    }

    /** The same cache with one set of entries per signed-in person. */
    public BaobabCache perUser() {
        return new BaobabCache(store, limits, name, fixedScope, true, counts);
    }

    /** The same cache shared by every workspace of the site, for values that do not depend on the workspace. */
    public BaobabCache siteWide() {
        return new BaobabCache(store, limits, name, SharedKeys.SITE, perUser, counts);
    }

    /** The value, when present and still readable as {@code type}. */
    public <T> Optional<T> get(String key, Class<T> type) {
        String full = key(key);
        T found = read(full, store.get(full), type);
        if (found != null) counts.hit(name, scope());
        else counts.miss(name, scope());
        return Optional.ofNullable(found);
    }

    /**
     * The value, computing and keeping it on a miss. Only one caller in the whole site computes a missing value; the
     * others wait up to the time it may take (at most 30 seconds or {@code ttl}) and then compute it themselves. A
     * {@code null} result is returned but not kept.
     */
    public <T> @Nullable T get(String key, Class<T> type, Duration ttl, Supplier<? extends @Nullable T> compute) {
        return get(key, (java.lang.reflect.Type) type, ttl, compute);
    }

    /**
     * Like {@link #get(String, Class, Duration, Supplier)}, for a generic type such as {@code List<Rate>}:
     * {@code get("all", new TypeReference<List<Rate>>() {}.getType(), ttl, this::load)}.
     */
    public <T> @Nullable T get(String key, java.lang.reflect.Type type, Duration ttl, Supplier<? extends @Nullable T> compute) {
        Duration kept = limits.ttl(ttl);
        String full = key(key);
        T found = read(full, store.get(full), type);
        if (found != null) {
            counts.hit(name, scope());
            return found;
        }
        String fill = fillKey(key);
        String token = UUID.randomUUID().toString();
        Duration lease = kept.compareTo(MAX_FILL_LEASE) < 0 ? kept : MAX_FILL_LEASE;
        if (!store.setIfAbsent(fill, token, lease)) {
            T waited = waitFor(full, fill, type, lease);
            if (waited != null) {
                counts.hit(name, scope());
                return waited;
            }
        }
        counts.miss(name, scope());
        try {
            T computed = compute.get();
            if (computed != null) write(full, computed, kept);
            return computed;
        } finally {
            store.deleteIfEquals(fill, token);
        }
    }

    public void put(String key, Object value, Duration ttl) {
        if (value == null) throw new BaobabValidationException("A cache cannot keep an empty value; use evict.");
        write(key(key), value, limits.ttl(ttl));
    }

    /** True when the entry was there. */
    public boolean evict(String key) {
        return store.delete(key(key));
    }

    /** Drops every entry of this cache in its scope (this workspace, this person or the site); the number dropped. */
    public long clear() {
        return store.deleteByPrefix(SharedKeys.prefix(scope(), KIND, name) + (perUser ? user() + ':' : ""));
    }

    public String name() {
        return name;
    }

    private <T> @Nullable T waitFor(String full, String fill, java.lang.reflect.Type type, Duration lease) {
        long deadline = System.nanoTime() + lease.toNanos();
        while (System.nanoTime() < deadline) {
            try {
                Thread.sleep(WAIT_STEP_MILLIS);
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                return null;
            }
            T found = read(full, store.get(full), type);
            if (found != null) return found;
            if (store.get(fill) == null) return read(full, store.get(full), type);
        }
        return null;
    }

    private void write(String full, Object value, Duration ttl) {
        String json = BaobabJsonUtils.toJson(value);
        if (json.length() > limits.maxValueChars()) {
            if (WARNED.add(name)) {
                log.warn("Cache {} skipped a value of {} characters, over the {} allowed; it is computed again when asked.",
                        name, json.length(), limits.maxValueChars());
            }
            return;
        }
        store.set(full, json, ttl);
    }

    private <T> @Nullable T read(String full, @Nullable String json, java.lang.reflect.Type type) {
        if (json == null) return null;
        Optional<T> value = BaobabJsonUtils.tryFromJson(json, type);
        if (value.isEmpty()) store.delete(full); // Written by older code, or as another type: a miss, and dropped.
        return value.orElse(null);
    }

    private String key(String key) {
        return SharedKeys.of(scope(), KIND, name, perUser ? user() + ':' + key : key);
    }

    private String fillKey(String key) {
        return SharedKeys.of(scope(), FILL, name, perUser ? user() + ':' + key : key);
    }

    private String scope() {
        if (fixedScope != null) return fixedScope;
        String tenant = TenantContext.current().map(execution -> execution.tenantId()).orElse(null);
        if (tenant == null) throw new BaobabValidationException("A workspace cache needs a workspace; use siteWide() outside one.");
        return tenant;
    }

    private static String user() {
        String user = TenantContext.current().map(execution -> execution.userId()).orElse(null);
        if (user == null || user.isBlank()) {
            throw new BaobabValidationException("A per-person cache needs a signed-in person.");
        }
        return user;
    }
}
