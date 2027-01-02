package com.baobab.cli;

import com.baobab.core.utils.BaobabFileAccess;
import com.baobab.core.exception.BaobabConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * {@code .baobab/local.properties}: this computer's own server settings for {@code baobab up}, such as
 * {@code baobab.redis.url}. Git ignores {@code .baobab/}, so a password here never reaches the repository; the file
 * should be readable only by its owner. Environment variables still win over it.
 */
final class LocalSettings {

    static final String FILE = "local.properties";

    private final Path file;
    private final Properties values = new Properties();

    private LocalSettings(Path file) {
        this.file = file;
        if (Files.isRegularFile(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                values.load(in);
            } catch (IOException unreadable) {
                throw new BaobabConfigurationException("Cannot read " + file + ": " + unreadable.getMessage());
            }
        }
    }

    static LocalSettings of(Workspace workspace) {
        return new LocalSettings(workspace.dataDir().resolve(FILE));
    }

    boolean exists() {
        return Files.isRegularFile(file);
    }

    /** The setting from the environment variable, else the file, else {@code fallback}. */
    String get(String property, String variable, String fallback) {
        String fromEnvironment = System.getenv(variable);
        if (fromEnvironment != null && !fromEnvironment.isBlank()) return fromEnvironment;
        return values.getProperty(property, fallback);
    }

    boolean has(String property, String variable) {
        return System.getenv(variable) != null || values.containsKey(property);
    }

    /** The server argument that adds the file to its settings, after the packaged ones. */
    String serverArgument() {
        // Forward slashes: Spring reads them on every system, a Windows path's backslashes included.
        return "--spring.config.additional-location=optional:file:" + file.toAbsolutePath().toString().replace('\\', '/');
    }

    /** True when other people on this computer can read the file. */
    boolean readableByOthers() {
        try {
            return BaobabFileAccess.othersCanRead(file);
        } catch (IOException | UnsupportedOperationException unreadable) {
            return false;
        }
    }

    Path file() {
        return file;
    }
}
