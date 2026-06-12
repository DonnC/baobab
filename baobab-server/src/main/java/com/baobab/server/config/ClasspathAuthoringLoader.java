package com.baobab.server.config;

import com.baobab.server.authoring.BaobabDocTypeAuthoringRequest;
import com.baobab.server.authoring.BaobabDocTypeAuthoringService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;

@Configuration
public class ClasspathAuthoringLoader {

    private static final String AUTHORING_RESOURCE_PATTERN = "classpath*:/baobab/authoring/*.document.json";

    @Bean
    @Order(110)
    public ApplicationRunner authoringBootstrapper(
            BaobabDocTypeAuthoringService authoringService,
            ObjectMapper objectMapper) {
        return ignored -> {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources(AUTHORING_RESOURCE_PATTERN);
            for (Resource resource : resources) {
                JsonNode schema = readSchema(resource, objectMapper);
                String documentType = requiredName(resource, schema);
                authoringService.save(documentType, new BaobabDocTypeAuthoringRequest(schema, null, null));
            }
        };
    }

    private JsonNode readSchema(Resource resource, ObjectMapper objectMapper) {
        try {
            return objectMapper.readTree(resource.getInputStream());
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to load authoring schema from " + resource.getDescription(), exception);
        }
    }

    private String requiredName(Resource resource, JsonNode schema) {
        String documentType = schema.path("name").asText(null);
        if (documentType == null || documentType.isBlank()) {
            throw new IllegalStateException("Authoring schema is missing name: " + resource.getDescription());
        }
        return documentType;
    }
}
