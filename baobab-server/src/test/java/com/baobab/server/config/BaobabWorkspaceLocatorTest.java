package com.baobab.server.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabWorkspaceLocatorTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldResolveWorkspaceRelativeRuntimePathsFromConfiguredRoot() throws Exception {
        Path workspaceRoot = tempDir.resolve("workspace");
        Files.createDirectories(workspaceRoot.resolve("baobab-apps"));
        Files.createDirectories(workspaceRoot.resolve("baobab-core"));
        Files.createDirectories(workspaceRoot.resolve("baobab-server"));

        BaobabBootstrapProperties properties = new BaobabBootstrapProperties();
        properties.setWorkspaceRoot(workspaceRoot.toString());

        BaobabWorkspaceLocator locator = new BaobabWorkspaceLocator(properties);

        assertThat(locator.runtimeSchemaRoot(".baobab/runtime-schema"))
                .isEqualTo(workspaceRoot.resolve(".baobab").resolve("runtime-schema").toAbsolutePath().normalize());
        assertThat(locator.filesRoot(".baobab/files"))
                .isEqualTo(workspaceRoot.resolve(".baobab").resolve("files").toAbsolutePath().normalize());
        assertThat(locator.resolveJdbcUrl("jdbc:h2:file:baobabDb;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"))
                .startsWith("jdbc:h2:file:" + workspaceRoot.resolve("baobabDb").toString().replace('\\', '/'))
                .endsWith(";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
    }

    @Test
    void shouldAcceptDeployedRuntimeWorkspaceRoot() throws Exception {
        Path workspaceRoot = tempDir.resolve("runtime-workspace");
        Files.createDirectories(workspaceRoot.resolve("baobab-apps"));
        Files.createDirectories(workspaceRoot.resolve(".baobab"));

        BaobabBootstrapProperties properties = new BaobabBootstrapProperties();
        properties.setWorkspaceRoot(workspaceRoot.toString());

        BaobabWorkspaceLocator locator = new BaobabWorkspaceLocator(properties);

        assertThat(locator.workspaceRoot()).isEqualTo(workspaceRoot.toAbsolutePath().normalize());
        assertThat(locator.appsRoot()).isEqualTo(workspaceRoot.resolve("baobab-apps").toAbsolutePath().normalize());
    }
}
