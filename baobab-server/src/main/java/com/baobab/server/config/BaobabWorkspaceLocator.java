package com.baobab.server.config;

import com.baobab.core.exception.BaobabConfigurationException;

import java.nio.file.Files;
import java.nio.file.Path;

public class BaobabWorkspaceLocator {

    private final BaobabBootstrapProperties properties;

    public BaobabWorkspaceLocator(BaobabBootstrapProperties properties) {
        this.properties = properties;
    }

    public Path workspaceRoot() {
        if (properties.getWorkspaceRoot() != null && !properties.getWorkspaceRoot().isBlank()) {
            Path configuredRoot = Path.of(properties.getWorkspaceRoot()).toAbsolutePath().normalize();
            ensureWorkspace(configuredRoot);
            return configuredRoot;
        }

        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null) {
            if (isWorkspaceRoot(current)) {
                return current;
            }
            current = current.getParent();
        }
        throw new BaobabConfigurationException("Unable to locate Baobab workspace root for installed app discovery");
    }

    public Path appsRoot() {
        Path appsRoot = workspaceRoot().resolve(properties.getAppsDirectory()).normalize();
        if (!Files.isDirectory(appsRoot)) {
            throw new BaobabConfigurationException("Baobab apps directory does not exist: " + appsRoot);
        }
        return appsRoot;
    }

    public Path installedAppsStatePath() {
        return workspaceRoot().resolve(".baobab").resolve("installed-apps.json").normalize();
    }

    private boolean isWorkspaceRoot(Path candidate) {
        return Files.isDirectory(candidate.resolve(properties.getAppsDirectory()))
                && Files.isDirectory(candidate.resolve("baobab-core"))
                && Files.isDirectory(candidate.resolve("baobab-server"));
    }

    private void ensureWorkspace(Path candidate) {
        if (!isWorkspaceRoot(candidate)) {
            throw new BaobabConfigurationException("Configured Baobab workspace root is invalid: " + candidate);
        }
    }
}
