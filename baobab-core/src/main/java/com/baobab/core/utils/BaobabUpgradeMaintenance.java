package com.baobab.core.utils;

import java.nio.file.Files;
import java.nio.file.Path;

/** Shared disk contract used by the operator CLI, HTTP gate and framework job worker. */
public final class BaobabUpgradeMaintenance {
    public static final String MARKER_PATH = ".baobab/state/upgrade-maintenance.json";
    private BaobabUpgradeMaintenance() { }
    public static boolean isActive(Path workspaceRoot) {
        // The marker's presence is authoritative: malformed JSON must not reopen traffic.
        return Files.exists(workspaceRoot.resolve(MARKER_PATH));
    }
}
