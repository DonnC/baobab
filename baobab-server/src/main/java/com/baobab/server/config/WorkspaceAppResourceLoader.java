package com.baobab.server.config;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.module.BaobabAppManifest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

@Component
public class WorkspaceAppResourceLoader {

    private static final String APP_MANIFEST_FILE = "baobab-app.json";
    private static final String METADATA_DIRECTORY = "src/main/resources/baobab/metadata";
    private static final String AUTHORING_DIRECTORY = "src/main/resources/baobab/authoring";

    private final BaobabWorkspaceLocator workspaceLocator;
    private final ObjectMapper objectMapper;

    public WorkspaceAppResourceLoader(BaobabWorkspaceLocator workspaceLocator, ObjectMapper objectMapper) {
        this.workspaceLocator = workspaceLocator;
        this.objectMapper = objectMapper;
    }

    public List<BaobabAppManifest> loadInstalledAppManifests() {
        return appModuleDirectories().stream()
                .map(this::manifestPath)
                .filter(Files::isRegularFile)
                .map(this::readAppManifest)
                .filter(BaobabAppManifest::installed)
                .filter(BaobabAppManifest::enabled)
                .sorted(Comparator.comparing(BaobabAppManifest::appId))
                .toList();
    }

    public List<BResourceDefinition> loadInstalledAppMetadata() {
        return appModuleDirectories().stream()
                .flatMap(moduleDir -> resourceFiles(moduleDir.resolve(METADATA_DIRECTORY), ".bresource.json").stream())
                .map(this::readDefinition)
                .sorted(Comparator.comparing(BResourceDefinition::resourceName))
                .toList();
    }

    public List<JsonNode> loadInstalledAppAuthoringSchemas() {
        return appModuleDirectories().stream()
                .flatMap(moduleDir -> resourceFiles(moduleDir.resolve(AUTHORING_DIRECTORY), ".document.json").stream())
                .map(this::readJson)
                .sorted(Comparator.comparing(schema -> schema.path("name").asText("")))
                .toList();
    }

    private List<Path> appModuleDirectories() {
        try (Stream<Path> stream = Files.list(workspaceLocator.appsRoot())) {
            return stream
                    .filter(Files::isDirectory)
                    .sorted()
                    .toList();
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to list installed app directories", exception);
        }
    }

    private Path manifestPath(Path moduleDir) {
        return moduleDir.resolve("src/main/resources").resolve(APP_MANIFEST_FILE);
    }

    private List<Path> resourceFiles(Path directory, String suffix) {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(directory)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(suffix))
                    .sorted()
                    .toList();
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to read installed app resources from " + directory, exception);
        }
    }

    private BaobabAppManifest readAppManifest(Path manifestPath) {
        try {
            return objectMapper.readValue(manifestPath.toFile(), BaobabAppManifest.class);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to load app manifest from " + manifestPath, exception);
        }
    }

    private BResourceDefinition readDefinition(Path resourcePath) {
        try {
            return objectMapper.readValue(resourcePath.toFile(), BResourceDefinition.class);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to load metadata from " + resourcePath, exception);
        }
    }

    private JsonNode readJson(Path resourcePath) {
        try {
            return objectMapper.readTree(resourcePath.toFile());
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to load authoring schema from " + resourcePath, exception);
        }
    }
}
