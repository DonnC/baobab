package com.baobab.core.settings;

/**
 * Reads workspaces' System Settings. {@code Baobab.settings()} is the short way to {@link #current()}. Values are
 * cached per workspace and refreshed when System Settings are saved; another server sees a change within 30 seconds.
 */
public interface BaobabSettingsProvider {

    /** The settings of the workspace the current request or job runs in; the main workspace's when there is none. */
    BaobabSettings current();

    /** One workspace's settings, such as during sign-in, before anyone is signed in. */
    BaobabSettings of(String tenantId);
}
