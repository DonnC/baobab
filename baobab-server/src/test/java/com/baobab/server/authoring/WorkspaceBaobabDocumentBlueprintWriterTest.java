package com.baobab.server.authoring;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.server.config.BaobabBootstrapProperties;
import com.baobab.server.config.BaobabWorkspaceLocator;
import com.baobab.core.module.InstalledAppsState;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceBaobabDocumentBlueprintWriterTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldPersistMetadataAndAuthoringIntoInstalledAppModule() throws Exception {
        ObjectMapper objectMapper = JsonMapper.builderWithJackson2Defaults().build();
        Path workspaceRoot = prepareWorkspace();
        Path appRoot = workspaceRoot.resolve("baobab-apps").resolve("baobab-testapp");
        Files.createDirectories(appRoot.resolve("src/main/resources/baobab/metadata"));
        Files.createDirectories(appRoot.resolve("src/main/resources/baobab/authoring"));
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(
                appRoot.resolve("src/main/resources/baobab-app.json").toFile(),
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
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(
                workspaceRoot.resolve(".baobab/installed-apps.json").toFile(),
                new InstalledAppsState(
                        1,
                        List.of(new InstalledAppsState.InstalledAppEntry("task", "baobab-testapp", true, true, 10))));

        WorkspaceAppResourceLoader loader = new WorkspaceAppResourceLoader(workspaceLocator(workspaceRoot), objectMapper);
        WorkspaceBaobabDocumentBlueprintWriter writer = new WorkspaceBaobabDocumentBlueprintWriter(
                objectMapper,
                workspaceLocator(workspaceRoot),
                loader);

        BResourceDefinition definition = new BResourceDefinition(
                "Tasker",
                "Tasker",
                "task",
                "tabTasker",
                true,
                "TSKR-{#####}",
                false,
                List.of(new BFieldDefinition(
                        "tasker-name",
                        "full_name",
                        "Full Name",
                        BFieldType.DATA,
                        FieldStorage.PHYSICAL,
                        true,
                        null,
                        true,
                        true)));

        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("name", "Tasker");
        schema.put("module", "task");
        schema.putArray("sections");

        writer.writeBlueprint(
                definition,
                new BaobabDocumentAuthoringRecord("Tasker", schema, null, null));

        assertThat(appRoot.resolve("src/main/resources/baobab/metadata/Tasker.bresource.json")).exists();
        assertThat(appRoot.resolve("src/main/resources/baobab/authoring/Tasker.document.json")).exists();
    }

    private Path prepareWorkspace() throws Exception {
        Path workspaceRoot = tempDir.resolve("workspace");
        Files.createDirectories(workspaceRoot.resolve("baobab-apps"));
        Files.createDirectories(workspaceRoot.resolve("baobab-core"));
        Files.createDirectories(workspaceRoot.resolve("baobab-server"));
        Files.createDirectories(workspaceRoot.resolve(".baobab"));
        return workspaceRoot;
    }

    private BaobabWorkspaceLocator workspaceLocator(Path workspaceRoot) {
        BaobabBootstrapProperties properties = new BaobabBootstrapProperties();
        properties.setWorkspaceRoot(workspaceRoot.toString());
        return new BaobabWorkspaceLocator(properties);
    }
}
