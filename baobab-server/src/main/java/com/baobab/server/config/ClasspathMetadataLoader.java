package com.baobab.server.config;

import tools.jackson.core.JacksonException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceFiles;
import com.baobab.core.metadata.BResourceRegistry;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;

@Configuration
public class ClasspathMetadataLoader {

    @Bean
    @Order(50)
    public ApplicationRunner metadataBootstrapper(
            BResourceRegistry registry,
            ObjectMapper objectMapper,
            WorkspaceAppResourceLoader appResourceLoader) {
        return ignored -> {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:/baobab/metadata/*.bresource.json");
            for (Resource resource : resources) {
                registry.register(readDefinition(resource, objectMapper));
            }
            appResourceLoader.loadInstalledAppMetadata().forEach(registry::register);
        };
    }

    private BResourceDefinition readDefinition(Resource resource, ObjectMapper objectMapper) {
        try {
            return BResourceFiles.requireFileName(objectMapper.readValue(resource.getInputStream(), BResourceDefinition.class),
                    resource.getFilename());
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to load metadata from " + resource.getDescription(), exception);
        }
    }
}
