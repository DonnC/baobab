package com.baobab.server.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@Configuration
@Profile("load-test")
public class LoadTestConfiguration {
    @Bean public static BeanFactoryPostProcessor loadTestSafetyGuard(Environment environment) {
        return factory -> {
            var properties = new BaobabDataSourceProperties();
            properties.setUrl(environment.getProperty("baobab.datasource.url"));
            properties.setUsername(environment.getProperty("baobab.datasource.username"));
            properties.setPassword(environment.getProperty("baobab.datasource.password"));
            properties.setDriverClassName(environment.getProperty("baobab.datasource.driver-class-name"));
            LoadTestSafety.validate(environment, properties);
        };
    }
    @RestController @Profile("load-test") public static class TestIdentityController {
        private final String runId;
        public TestIdentityController(Environment environment) { this.runId = environment.getRequiredProperty("baobab.testing.run-id"); }
        @GetMapping("/api/testing/identity") public Map<String, String> identity() { return Map.of("runId", runId); }
    }
}
