package com.baobab.server.config;

import com.baobab.core.generator.BaobabSourceWrites;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Appends each file the server writes or deletes to {@code .baobab/dev/server-writes.log} in the workspace,
 * one {@code <sha-256 or -> <tab> <absolute path>} line each. {@code baobab dev} skips the rebuild and restart
 * when every changed file still matches a line here, so a Desk design save no longer restarts the backend.
 * A developer's later edit to the same file changes its hash, so it still triggers a rebuild.
 */
@Slf4j
public class WorkspaceSourceWrites implements BaobabSourceWrites {

    static final String LOG_PATH = ".baobab/dev/server-writes.log";
    static final String DELETED = "-";

    private final BaobabWorkspaceLocator workspaceLocator;

    public WorkspaceSourceWrites(BaobabWorkspaceLocator workspaceLocator) {
        this.workspaceLocator = workspaceLocator;
    }

    @Override
    public synchronized void record(Path path) {
        try {
            Path file = path.toAbsolutePath().normalize();
            Path logFile = workspaceLocator.workspaceRoot().resolve(LOG_PATH);
            Files.createDirectories(logFile.getParent());
            String line = hash(file) + "\t" + file + "\n";
            Files.writeString(logFile, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException exception) {
            // Only the development loop reads this; a failure costs at most one unneeded restart.
            log.debug("Could not record server write of {}", path, exception);
        }
    }

    static String hash(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return DELETED;
        }
        try (InputStream input = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            for (int read = input.read(buffer); read >= 0; read = input.read(buffer)) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}
