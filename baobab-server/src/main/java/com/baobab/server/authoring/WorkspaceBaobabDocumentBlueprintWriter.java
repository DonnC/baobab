package com.baobab.server.authoring;

import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.JsonNode;
import tools.jackson.core.JacksonException;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.generator.BaobabSourceWrites;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceFiles;
import com.baobab.server.config.BaobabWorkspaceLocator;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Component
public class WorkspaceBaobabDocumentBlueprintWriter {

    private static final String RESOURCE_DIRECTORY = "src/main/resources/baobab";
    private static final String AUTHORING_DIRECTORY = "authoring";
    private static final String METADATA_DIRECTORY = "metadata";

    private final ObjectMapper objectMapper;
    private final BaobabWorkspaceLocator workspaceLocator;
    private final WorkspaceAppResourceLoader appResourceLoader;
    private BaobabSourceWrites sourceWrites = BaobabSourceWrites.NONE;

    public WorkspaceBaobabDocumentBlueprintWriter(
            ObjectMapper objectMapper,
            BaobabWorkspaceLocator workspaceLocator,
            WorkspaceAppResourceLoader appResourceLoader) {
        this.objectMapper = objectMapper;
        this.workspaceLocator = workspaceLocator;
        this.appResourceLoader = appResourceLoader;
    }

    @Autowired(required = false)
    public void setSourceWrites(BaobabSourceWrites sourceWrites) {
        this.sourceWrites = sourceWrites == null ? BaobabSourceWrites.NONE : sourceWrites;
    }

    public void writeBlueprint(BResourceDefinition definition, BaobabDocumentAuthoringRecord record) {
        Path resourceRoot = resolveResourceRoot(definition);
        Path metadataPath = resourceRoot.resolve(METADATA_DIRECTORY)
                .resolve(definition.resourceName() + ".bresource.json");
        Path authoringPath = resourceRoot.resolve(AUTHORING_DIRECTORY)
                .resolve(record.documentType() + ".document.json");
        try {
            Files.createDirectories(metadataPath.getParent());
            Files.createDirectories(authoringPath.getParent());
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(metadataPath.toFile(), BResourceFiles.content(definition, objectMapper));
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(authoringPath.toFile(), form(record.vantSchema()));
            sourceWrites.record(metadataPath);
            sourceWrites.record(authoringPath);
        } catch (IOException | JacksonException exception) {
            throw new BaobabConfigurationException(
                    "Failed to persist document blueprint for " + definition.resourceName(),
                    exception);
        }
    }

    /** The form file without the table name, which Baobab chooses. */
    private static JsonNode form(JsonNode schema) {
        if (!(schema instanceof ObjectNode object) || !(object.get("metadata") instanceof ObjectNode metadata)
                || !metadata.has("table_name")) {
            return schema;
        }
        ObjectNode copy = object.deepCopy();
        ((ObjectNode) copy.get("metadata")).remove("table_name");
        return copy;
    }

    public void deleteBlueprint(BResourceDefinition definition) {
        Path resourceRoot = resolveResourceRoot(definition);
        Path metadataPath = resourceRoot.resolve(METADATA_DIRECTORY)
                .resolve(definition.resourceName() + ".bresource.json");
        Path authoringPath = resourceRoot.resolve(AUTHORING_DIRECTORY)
                .resolve(definition.resourceName() + ".document.json");
        deleteIfExists(metadataPath);
        deleteIfExists(authoringPath);
    }

    private void deleteIfExists(Path path) {
        try {
            Files.deleteIfExists(path);
            sourceWrites.record(path);
        } catch (IOException | JacksonException exception) {
            throw new BaobabConfigurationException(
                    "Failed to delete persisted document blueprint " + path.getFileName(),
                    exception);
        }
    }

    private Path resolveResourceRoot(BResourceDefinition definition) {
        if (definition.coreDocument()) {
            return workspaceLocator.workspaceRoot()
                    .resolve("baobab-core")
                    .resolve(RESOURCE_DIRECTORY)
                    .normalize();
        }
        return appResourceLoader.findConfiguredAppModule(definition.module())
                .map(WorkspaceAppResourceLoader.ConfiguredAppModule::moduleDir)
                .map(moduleDir -> moduleDir.resolve(RESOURCE_DIRECTORY).normalize())
                .orElseThrow(() -> new BaobabConfigurationException(
                        "No installed app module was found for document module " + definition.module()));
    }
}
