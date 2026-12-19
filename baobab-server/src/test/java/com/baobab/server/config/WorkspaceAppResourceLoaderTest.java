package com.baobab.server.config;

import com.baobab.core.module.InstalledAppsState;
import com.baobab.core.module.BaobabAppManifest;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceAppResourceLoaderTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldLoadInstalledAppResourcesFromDeployedLayout() throws Exception {
        ObjectMapper objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
        Path workspaceRoot = tempDir.resolve("runtime-workspace");
        Path appRoot = workspaceRoot.resolve("baobab-apps").resolve("baobab-testapp");
        Files.createDirectories(appRoot.resolve("baobab/metadata"));
        Files.createDirectories(appRoot.resolve("baobab/authoring"));
        Files.createDirectories(appRoot.resolve("db/changelog/updates"));
        Files.createDirectories(workspaceRoot.resolve(".baobab"));

        objectMapper.writerWithDefaultPrettyPrinter().writeValue(
                appRoot.resolve("baobab-app.json").toFile(),
                new BaobabAppManifest(
                        "task",
                        "baobab-testapp",
                        "Task",
                        "com.baobab.testapp",
                        "baobab-testapp",
                        "0.1.0",
                        "1",
                        List.of("baobab-core"),
                        true,
                        true,
                        "Baobab Team",
                        "Task app"));
        Files.writeString(appRoot.resolve("baobab/metadata/Task.bresource.json"), """
                {
                  "resource_name": "Task",
                  "resource_label": "Task",
                  "module": "task",
                  "table_name": "tabTask",
                  "tenant_scoped": true,
                  "autoname": "TSK-{#####}",
                  "fields": []
                }
                """);
        Files.writeString(appRoot.resolve("baobab/authoring/Task.document.json"), """
                {
                  "name": "Task",
                  "module": "task",
                  "sections": []
                }
                """);
        Files.writeString(appRoot.resolve("db/changelog/updates/202606150001_sync_task.xml"), "<databaseChangeLog/>");
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(
                workspaceRoot.resolve(".baobab/installed-apps.json").toFile(),
                new InstalledAppsState(
                        1,
                        List.of(new InstalledAppsState.InstalledAppEntry("task", "baobab-testapp", true, true, 10))));

        WorkspaceAppResourceLoader loader = new WorkspaceAppResourceLoader(workspaceLocator(workspaceRoot), objectMapper);

        assertThat(loader.loadInstalledAppManifests()).hasSize(1);
        assertThat(loader.loadInstalledAppMetadata()).extracting("resourceName").containsExactly("Task");
        assertThat(loader.loadInstalledAppAuthoringSchemas()).hasSize(1);
        assertThat(loader.configuredAppModules()).singleElement()
                .extracting(configured -> configured.changelogFiles().size())
                .isEqualTo(1);
    }

    @Test
    void shouldTreatMissingStateFileAsNoInstalledApps() throws Exception {
        Path workspaceRoot = tempDir.resolve("fresh-clone");
        Files.createDirectories(workspaceRoot.resolve("baobab-apps").resolve("baobab-testapp"));
        Files.createDirectories(workspaceRoot.resolve(".baobab"));

        WorkspaceAppResourceLoader loader = new WorkspaceAppResourceLoader(
                workspaceLocator(workspaceRoot), tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build());

        assertThat(loader.configuredAppModules()).isEmpty();
        assertThat(loader.loadInstalledAppMetadata()).isEmpty();
    }

    private BaobabWorkspaceLocator workspaceLocator(Path workspaceRoot) {
        BaobabBootstrapProperties properties = new BaobabBootstrapProperties();
        properties.setWorkspaceRoot(workspaceRoot.toString());
        return new BaobabWorkspaceLocator(properties);
    }
}
