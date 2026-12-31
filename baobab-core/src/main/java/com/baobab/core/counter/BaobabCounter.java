package com.baobab.core.counter;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.shared.SharedLimits;
import com.baobab.core.security.TenantContext;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One named counter, shared by every server of the site and kept apart for each workspace. Each key counts on its
 * own: {@code add} is atomic, so two servers adding at once never lose a count. A key is kept for {@link #keptFor}
 * from its first add, then starts again from zero.
 */
public final class BaobabCounter {
    static final String KIND = "count";
    private static final int MAX_KEYS = 1_000;

    private final BaobabSharedStore store;
    private final SharedLimits limits;
    private final String name;
    private final Duration kept;
    private final String fixedScope;

    BaobabCounter(BaobabSharedStore store, SharedLimits limits, String name, Duration kept, String fixedScope) {
        this.store = store;
        this.limits = limits;
        this.name = SharedKeys.checked(name, "counter name");
        this.kept = limits.ttl(kept);
        this.fixedScope = fixedScope;
    }

    /** The same counter for the whole site, not one per workspace. */
    public BaobabCounter siteWide() {
        return new BaobabCounter(store, limits, name, kept, SharedKeys.SITE);
    }

    /** The same counter in a named workspace, for work that runs outside one, such as a site-wide job. */
    public BaobabCounter inWorkspace(String workspace) {
        if (workspace == null || workspace.isBlank()) throw new BaobabValidationException("Name the workspace.");
        return new BaobabCounter(store, limits, name, kept, workspace);
    }

    /** The same counter, with each key kept this long from its first add (no longer than the site allows). */
    public BaobabCounter keptFor(Duration kept) {
        return new BaobabCounter(store, limits, name, kept, fixedScope);
    }

    /** Adds one and returns the new count. */
    public long add(String key) {
        return add(key, 1);
    }

    /** Adds {@code by} (it may be negative) and returns the new count. */
    public long add(String key, long by) {
        return store.increment(key(key), by, kept);
    }

    /** The count, or 0 if nothing was added yet (or it has expired). */
    public long get(String key) {
        return number(store.get(key(key)));
    }

    /** Counts for many keys in one call, in the order given; at most 1,000 keys. */
    public Map<String, Long> getAll(List<String> keys) {
        if (keys.size() > MAX_KEYS) throw new BaobabValidationException("Ask for at most " + MAX_KEYS + " counts at a time.");
        List<String> stored = new ArrayList<>(keys.size());
        keys.forEach(key -> stored.add(key(key)));
        List<String> values = store.getAll(stored);
        Map<String, Long> counts = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) counts.put(keys.get(i), number(values.get(i)));
        return counts;
    }

    /** Back to zero. */
    public void reset(String key) {
        store.delete(key(key));
    }

    public String name() {
        return name;
    }

    private String key(String key) {
        if (key == null || key.isBlank()) throw new BaobabValidationException("A counter key cannot be empty.");
        String scope = fixedScope != null ? fixedScope
                : TenantContext.current().map(execution -> execution.tenantId()).orElse(SharedKeys.SITE);
        return SharedKeys.of(scope, KIND, name, key);
    }

    private static long number(String value) {
        if (value == null) return 0;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException notACount) {
            return 0;
        }
    }
}
