package com.baobab.core.security;

import java.time.Instant;
import java.util.List;

/**
 * Rotating the site key: a new key for new Secret values, every stored value encrypted again with it in a background
 * job, then the old key retired once nothing uses it. Desk and {@code /api/system/secret-keys} use this; apps get it
 * with {@code Baobab.service(BaobabKeyRotation.class)}. Each step is recorded in the audit log and tells System
 * Managers by notification.
 */
public interface BaobabKeyRotation {

    /** One key the site holds: whether it encrypts new values, and whether stored values still need it. */
    record KeyState(String id, boolean current, boolean inUse) { }

    /** The latest rotation, with the background job that re-encrypts. */
    record Rotation(String job, Instant rotatedAt, String fromKey, String toKey, String by) { }

    /**
     * @param source    where the keys come from, such as the key folder or {@code BAOBAB_SECRET_KEY}; never a key
     * @param rotatable whether {@link #rotate} makes a new key here; otherwise the deployment supplies it
     */
    record Status(String currentKey, String source, boolean rotatable, List<KeyState> keys, Rotation latest) { }

    Status status();

    /**
     * Makes a new current key (where the deployment supplies keys, keeps the current one) and queues the job that
     * encrypts every stored secret with it. Returns the job's name. Refused while a rotation is still running.
     */
    String rotate();

    /** Moves keys no stored value uses any more out of the key folder (into {@code retired/}); returns their ids. */
    List<String> retire();
}
