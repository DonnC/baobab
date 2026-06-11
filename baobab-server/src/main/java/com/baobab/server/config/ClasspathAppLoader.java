package com.baobab.server.config;

import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;

@Configuration
public class ClasspathAppLoader {

    @Bean
    @Order(60)
    public ApplicationRunner appBootstrapper(BaobabAppRegistry registry, ObjectMapper objectMapper) {
        return ignored -> {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:/baobab-app.json");
            for (Resource resource : resources) {
                registry.register(readManifest(resource, objectMapper));
            }
        };
    }

    private BaobabAppManifest readManifest(Resource resource, ObjectMapper objectMapper) {
        try {
            return objectMapper.readValue(resource.getInputStream(), BaobabAppManifest.class);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to load app manifest from " + resource.getDescription(), exception);
        }
    }
}
