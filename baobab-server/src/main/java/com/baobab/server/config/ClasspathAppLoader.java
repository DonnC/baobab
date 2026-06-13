package com.baobab.server.config;

import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

@Configuration
public class ClasspathAppLoader {

    @Bean
    @Order(60)
    public ApplicationRunner appBootstrapper(BaobabAppRegistry registry, WorkspaceAppResourceLoader appResourceLoader) {
        return ignored -> appResourceLoader.loadInstalledAppManifests().forEach(registry::register);
    }
}
