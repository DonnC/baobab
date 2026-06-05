package com.baobab.core.generator;

import freemarker.template.Configuration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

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
        return new BaobabGeneratorService(freemarkerConfig, migrationService);
    }
}
