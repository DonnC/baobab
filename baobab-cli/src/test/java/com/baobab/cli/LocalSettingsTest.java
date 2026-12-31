package com.baobab.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalSettingsTest {

    @TempDir Path root;

    @Test
    void readsTheFileAndHandsItToTheServerAfterItsOwnSettings() throws Exception {
        Workspace workspace = new Workspace(root);
        assertThat(LocalSettings.of(workspace).exists()).isFalse();
        Files.createDirectories(workspace.dataDir());
        Path file = workspace.dataDir().resolve(LocalSettings.FILE);
        Files.writeString(file, "baobab.redis.url=redis://127.0.0.1:6380\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));

        LocalSettings settings = LocalSettings.of(workspace);
        assertThat(settings.exists()).isTrue();
        assertThat(settings.get("baobab.redis.url", "BAOBAB_TEST_UNSET_VARIABLE", "fallback")).isEqualTo("redis://127.0.0.1:6380");
        assertThat(settings.get("baobab.other", "BAOBAB_TEST_UNSET_VARIABLE", "fallback")).isEqualTo("fallback");
        assertThat(settings.serverArgument()).isEqualTo("--spring.config.additional-location=optional:file:" + file.toAbsolutePath());
        assertThat(settings.readableByOthers()).isFalse();
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        assertThat(LocalSettings.of(workspace).readableByOthers()).isTrue();
    }
}
