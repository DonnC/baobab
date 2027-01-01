package com.baobab.core.ephemeral;

import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;

/**
 * Short-lived values every server shares, gone by themselves when their time is up: one-time links and codes,
 * confirmation tokens, a half-filled wizard. Reached through {@code Baobab.ephemeral(name)}.
 *
 * <pre>{@code
 * // A one-time link: only a hash of the token is stored, and taking it uses it up
 * String token = Baobab.ephemeral("loan.offer-links").keptFor(Duration.ofHours(24)).issue(offerName);
 * Optional<String> offer = Baobab.ephemeral("loan.offer-links").take(token);
 *
 * // A value under a name of your own: a wizard draft per person
 * Baobab.ephemeral("loan.wizard").keptFor(Duration.ofHours(2)).put(userId, draftJson);
 * }</pre>
 */
public final class BaobabEphemeral {
    private final BaobabSharedStore store;

    public BaobabEphemeral(BaobabSharedStore store) {
        this.store = store;
    }

    /** The values with this name (letters, digits, {@code . _ -}); kept per workspace unless {@link Ephemeral#siteWide()}. */
    public Ephemeral named(String name) {
        return new Ephemeral(store, SharedKeys.checked(name, "ephemeral name"), Ephemeral.DEFAULT_KEPT, null);
    }
}
