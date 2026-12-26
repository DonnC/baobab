package com.baobab.core.security;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.CommittedEffects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Resolved permissions, keyed by tenant and identity, so a request does not reload users, roles and
 * permission rows. Any change to a User, Role or RolePermission clears it on this server, and again
 * after the change commits, when {@link PermissionsChanged} is published so other servers sharing
 * the database can clear theirs too.
 */
@Component
public class BaobabPermissionCache {

    private static final int MAX_ENTRIES = 10_000;

    private final Duration ttl;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicLong generation = new AtomicLong();

    private final ApplicationEventPublisher events;
    /** Run before an entry is served, so changes made by other servers are noticed first; see BaobabPermissionSync. */
    private volatile Runnable beforeRead = () -> {};

    public BaobabPermissionCache(@Value("${baobab.security.permission-cache-seconds:30}") long ttlSeconds,
                                 ApplicationEventPublisher events) {
        this.ttl = Duration.ofSeconds(Math.max(0, ttlSeconds));
        this.events = events;
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key, Supplier<T> loader) {
        // Run even with the cache off: the check also refreshes the records permissions are loaded from.
        beforeRead.run();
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
        CommittedEffects.run(() -> {
            clear();
            events.publishEvent(new PermissionsChanged());
        });
    }

    /** Sets the check run before each read: it must be cheap, and it may clear entries. */
    public void beforeRead(Runnable check) {
        this.beforeRead = check == null ? () -> {} : check;
    }

    /** Clears this server's entries without announcing it, for a change another server made. */
    public void clearLocal() {
        clear();
    }

    /** Published once a permission-relevant change has committed on this server. */
    public record PermissionsChanged() {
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
