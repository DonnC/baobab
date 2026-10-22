package com.baobab.core.generator;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import freemarker.template.Configuration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration
public class BaobabGeneratorTestConfiguration {

    @Bean
    public Configuration freemarkerConfig() {
        Configuration cfg = new Configuration(Configuration.VERSION_2_3_32);
        cfg.setClassForTemplateLoading(this.getClass(), "/templates");
        cfg.setDefaultEncoding("UTF-8");
        return cfg;
    }

    @Bean
    public BaobabGeneratorService baobabGeneratorService(Configuration freemarkerConfig,
            BaobabMigrationService migrationService) {
        return new BaobabGeneratorService(freemarkerConfig, migrationService, resourceRegistry());
    }

    @Bean
    public BResourceRegistry resourceRegistry() {
        return new InMemoryBResourceRegistry();
    }
}
