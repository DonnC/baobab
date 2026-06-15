package com.baobab.server.config;

import com.baobab.core.exception.BaobabConfigurationException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class BaobabWorkspaceLocator {

    private static final String DEFAULT_RUNTIME_SCHEMA_PATH = ".baobab/runtime-schema";
    private static final String DEFAULT_FILES_PATH = ".baobab/files";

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

    public Path runtimeSchemaRoot(String configuredPath) {
        return resolveWorkspacePath(configuredPath, DEFAULT_RUNTIME_SCHEMA_PATH);
    }

    public Path filesRoot(String configuredPath) {
        return resolveWorkspacePath(configuredPath, DEFAULT_FILES_PATH);
    }

    public String resolveJdbcUrl(String jdbcUrl) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            return jdbcUrl;
        }
        String prefix = "jdbc:h2:file:";
        if (!jdbcUrl.startsWith(prefix)) {
            return jdbcUrl;
        }
        String descriptor = jdbcUrl.substring(prefix.length());
        int optionsIndex = descriptor.indexOf(';');
        String rawPath = optionsIndex >= 0 ? descriptor.substring(0, optionsIndex) : descriptor;
        String suffix = optionsIndex >= 0 ? descriptor.substring(optionsIndex) : "";
        Path candidate = Paths.get(rawPath);
        if (!candidate.isAbsolute()) {
            candidate = workspaceRoot().resolve(candidate).normalize();
        }
        return prefix + candidate.toString().replace('\\', '/') + suffix;
    }

    private Path resolveWorkspacePath(String configuredPath, String defaultRelativePath) {
        String effectivePath = configuredPath == null || configuredPath.isBlank() ? defaultRelativePath : configuredPath;
        Path candidate = Path.of(effectivePath);
        if (!candidate.isAbsolute()) {
            candidate = workspaceRoot().resolve(candidate).normalize();
        }
        return candidate.toAbsolutePath().normalize();
    }

    private boolean isWorkspaceRoot(Path candidate) {
        return isSourceWorkspaceRoot(candidate) || isRuntimeWorkspaceRoot(candidate);
    }

    private boolean isSourceWorkspaceRoot(Path candidate) {
        return Files.isDirectory(candidate.resolve(properties.getAppsDirectory()))
                && Files.isDirectory(candidate.resolve("baobab-core"))
                && Files.isDirectory(candidate.resolve("baobab-server"));
    }

    private boolean isRuntimeWorkspaceRoot(Path candidate) {
        return Files.isDirectory(candidate.resolve(properties.getAppsDirectory()))
                && Files.isDirectory(candidate.resolve(".baobab"));
    }

    private void ensureWorkspace(Path candidate) {
        if (!isWorkspaceRoot(candidate)) {
            throw new BaobabConfigurationException("Configured Baobab workspace root is invalid: " + candidate);
        }
    }
}
