package com.baobab.core.security;

/**
 * Applications people sign in to with their Baobab account, in the current workspace. Create and change one like any
 * document, {@code Baobab.create("ConnectedApp", values)}; this adds what saving does not do.
 */
public interface BaobabConnectedApps {

    /** Whether this deployment signs people in to other applications: {@code baobab.security.sso.enabled}. */
    boolean enabled();

    /**
     * Gives a Server app a new secret and returns it. Only its hash is kept, so this is the one time it can be read;
     * the old secret stops working.
     */
    String newSecret(String name);

    /** Signs a user out of the app and forgets what they allowed it, so it asks again. */
    void withdraw(String name, String username);
}
