package com.baobab.core.security;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.CommittedEffects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Resolved permissions, keyed by tenant and identity, so a request does not reload users, roles and
 * permission rows. Any change to a User, Role or RolePermission clears it on this server, and again
 * after the change commits; other servers pick changes up when their entries expire.
 */
@Component
public class BaobabPermissionCache {

    private static final int MAX_ENTRIES = 10_000;

    private final Duration ttl;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicLong generation = new AtomicLong();

    public BaobabPermissionCache(@Value("${baobab.security.permission-cache-seconds:30}") long ttlSeconds) {
        this.ttl = Duration.ofSeconds(Math.max(0, ttlSeconds));
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key, Supplier<T> loader) {
        if (ttl.isZero()) {
            return loader.get();
        }
        long loadedAt = generation.get();
        Instant now = Instant.now();
        Entry cached = entries.get(key);
        if (cached != null && cached.generation() == loadedAt && cached.expiresAt().isAfter(now)) {
            return (T) cached.value();
        }
        T value = loader.get();
        // A change during the load may have been missed, so only keep values loaded in one generation.
        if (generation.get() == loadedAt) {
            if (entries.size() >= MAX_ENTRIES) {
                entries.clear();
            }
            entries.put(key, new Entry(value, loadedAt, now.plus(ttl)));
        }
        return value;
    }

    public void invalidateAll() {
        clear();
        CommittedEffects.run(this::clear);
    }

    @BaobabHook(resource = BaobabConstants.Resources.USER, event = HookEvent.AFTER_SAVE)
    public void userSaved() {
        invalidateAll();
    }

    @BaobabHook(resource = BaobabConstants.Resources.USER, event = HookEvent.AFTER_DELETE)
    public void userDeleted() {
        invalidateAll();
    }

    @BaobabHook(resource = BaobabConstants.Resources.ROLE, event = HookEvent.AFTER_SAVE)
    public void roleSaved() {
        invalidateAll();
    }

    @BaobabHook(resource = BaobabConstants.Resources.ROLE, event = HookEvent.AFTER_DELETE)
    public void roleDeleted() {
        invalidateAll();
    }

    @BaobabHook(resource = BaobabConstants.Resources.ROLE_PERMISSION, event = HookEvent.AFTER_SAVE)
    public void permissionSaved() {
        invalidateAll();
    }

    @BaobabHook(resource = BaobabConstants.Resources.ROLE_PERMISSION, event = HookEvent.AFTER_DELETE)
    public void permissionDeleted() {
        invalidateAll();
    }

    private void clear() {
        generation.incrementAndGet();
        entries.clear();
    }

    private record Entry(Object value, long generation, Instant expiresAt) {
    }
}
