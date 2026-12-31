package com.baobab.server.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.stream.Stream;

/**
 * Keeps the embedded database file and the log folder readable by the server's own account only. They hold password
 * hashes, emails and record text; without this they take the host's default (often readable by every local account).
 * Does nothing on file systems without POSIX permissions, where the deployment's folder access applies.
 */
@Component
@Order(0)
class DataFilePermissions implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DataFilePermissions.class);
    private final Environment environment;

    DataFilePermissions(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        String url = environment.getProperty("baobab.datasource.url", environment.getProperty("spring.datasource.url", ""));
        if (url.startsWith("jdbc:h2:file:")) {
            Path base = Path.of(url.substring("jdbc:h2:file:".length()).split(";", 2)[0]).toAbsolutePath().normalize();
            Path folder = base.getParent();
            if (folder != null && !folder.equals(Path.of("").toAbsolutePath().normalize())) restrict(folder, "rwx------");
            for (String suffix : new String[] {".mv.db", ".trace.db", ".lock.db"}) {
                restrict(Path.of(base + suffix), "rw-------");
            }
        }
        Path logs = Path.of(environment.getProperty("baobab.logging.root-path", ".baobab/logs")).toAbsolutePath().normalize();
        if (Files.isDirectory(logs)) {
            restrict(logs, "rwx------");
            try (Stream<Path> files = Files.list(logs)) {
                files.filter(Files::isRegularFile).forEach(file -> restrict(file, "rw-------"));
            } catch (IOException unreadable) {
                log.debug("Log folder {} could not be listed", logs, unreadable);
            }
        }
    }

    static void restrict(Path path, String permissions) {
        if (!Files.exists(path) || !path.getFileSystem().supportedFileAttributeViews().contains("posix")) return;
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(permissions));
        } catch (IOException | UnsupportedOperationException | SecurityException failed) {
            log.warn("Could not make {} readable by this account only: {}", path, failed.getMessage());
        }
    }
}
