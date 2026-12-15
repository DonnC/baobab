package com.baobab.server.config;

import tools.jackson.core.JacksonException;
import com.baobab.server.authoring.BaobabDocumentAuthoringRequest;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

@Configuration
public class ClasspathAuthoringLoader {

    private static final String AUTHORING_RESOURCE_PATTERN = "classpath*:/baobab/authoring/*.document.json";

    @Bean
    @Order(110)
    public ApplicationRunner authoringBootstrapper(
            BaobabDocumentAuthoringService authoringService,
            ObjectMapper objectMapper,
            WorkspaceAppResourceLoader appResourceLoader) {
        return ignored -> {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources(AUTHORING_RESOURCE_PATTERN);
            Map<String, String> sources = new HashMap<>();
            for (Resource resource : resources) {
                JsonNode schema = readSchema(resource, objectMapper);
                String documentType = requiredName(resource, schema);
                String previous = sources.putIfAbsent(documentType, resource.getDescription());
                if (previous != null) {
                    // Which copy wins would depend on classpath order, so refuse to guess.
                    throw new IllegalStateException("Document " + documentType + " is defined twice: "
                            + previous + " and " + resource.getDescription());
                }
                authoringService.seedBundled(documentType, new BaobabDocumentAuthoringRequest(schema, null, null));
            }
            for (JsonNode schema : appResourceLoader.loadInstalledAppAuthoringSchemas()) {
                String documentType = requiredName(null, schema);
                authoringService.seedBundled(documentType, new BaobabDocumentAuthoringRequest(schema, null, null));
            }
        };
    }

    private JsonNode readSchema(Resource resource, ObjectMapper objectMapper) {
        try {
            return objectMapper.readTree(resource.getInputStream());
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to load authoring schema from " + resource.getDescription(), exception);
        }
    }

    private String requiredName(Resource resource, JsonNode schema) {
        String documentType = schema.path("name").asString(null);
        if (documentType == null || documentType.isBlank()) {
            String source = resource == null ? "workspace-installed app authoring schema" : resource.getDescription();
            throw new IllegalStateException("Authoring schema is missing name: " + source);
        }
        return documentType;
    }
}
