package com.baobab.server.config;

import java.nio.file.Files;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;
import java.nio.file.Path;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class LoadTestSafetyTest {
    @Test void refusesNormalDatabaseBeforeOpeningConnections() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("load-test");
        var properties = new BaobabDataSourceProperties();
        properties.setUrl("jdbc:h2:file:./baobabDb");
        assertThrows(IllegalStateException.class, () -> LoadTestSafety.validate(environment, properties));
        properties.setUrl("jdbc:postgresql://localhost/real_business_data");
        assertThrows(IllegalStateException.class, () -> LoadTestSafety.validate(environment, properties));
    }
    @Test void acceptsPostgresOnlyWithRunBoundOwnershipMarkerAndExactLoopbackDatabase() throws Exception {
        String id = UUID.randomUUID().toString();
        Path root = Path.of(".baobab", "test-runs", id).toAbsolutePath();
        Files.createDirectories(root);
        try {
            var environment = new MockEnvironment().withProperty("baobab.testing.run-id", id)
                    .withProperty("baobab.testing.run-root", root.toString())
                    .withProperty("baobab.testing.database", "postgres")
                    .withProperty("baobab.files.root-path", root.resolve("files").toString())
                    .withProperty("baobab.bootstrap.workspace", root.resolve("schema").toString())
                    .withProperty("server.address", "127.0.0.1")
                    .withProperty("baobab.security.development-actor-auth-enabled", "false")
                    .withProperty("baobab.runtime.mode", "live");
            environment.setActiveProfiles("load-test");
            var properties = new BaobabDataSourceProperties();
            String database = "baobab_load_" + id.replace("-", "");
            properties.setUrl("jdbc:postgresql://127.0.0.1:32123/" + database);
            properties.setUsername("baobab_test"); properties.setPassword("random-test-password");
            properties.setDriverClassName("org.postgresql.Driver");
            assertThrows(IllegalStateException.class, () -> LoadTestSafety.validate(environment, properties));
            Files.writeString(root.resolve("postgres.json"), JsonMapper.builderWithJackson2Defaults().build()
                    .writeValueAsString(Map.of("run_id", id, "container_id", "a".repeat(64),
                            "host_port", 32123, "database", database)));
            assertDoesNotThrow(() -> LoadTestSafety.validate(environment, properties));
            environment.setProperty("baobab.datasource.url", properties.getUrl());
            environment.setProperty("baobab.datasource.username", properties.getUsername());
            environment.setProperty("baobab.datasource.password", properties.getPassword());
            environment.setProperty("baobab.datasource.driver-class-name", properties.getDriverClassName());
            assertDoesNotThrow(() -> LoadTestConfiguration.loadTestSafetyGuard(environment)
                    .postProcessBeanFactory(new DefaultListableBeanFactory()));
            properties.setUrl("jdbc:postgresql://127.0.0.1:5432/business_data");
            assertThrows(IllegalStateException.class, () -> LoadTestSafety.validate(environment, properties));
        } finally {
            Files.deleteIfExists(root.resolve("postgres.json"));
            Files.deleteIfExists(root);
        }
    }
    @Test void acceptsOnlyFreshRunDatabaseAndIsolatedPaths() {
        String id = UUID.randomUUID().toString();
        String root = Path.of(".baobab", "test-runs", id).toAbsolutePath().toString();
        var environment = new MockEnvironment().withProperty("baobab.testing.run-id", id)
                .withProperty("baobab.testing.run-root", root)
                .withProperty("baobab.files.root-path", Path.of(root, "files").toString())
                .withProperty("baobab.bootstrap.workspace", Path.of(root, "schema").toString())
                .withProperty("server.address", "127.0.0.1")
                .withProperty("baobab.security.development-actor-auth-enabled", "false")
                .withProperty("baobab.runtime.mode", "live");
        environment.setActiveProfiles("load-test");
        var properties = new BaobabDataSourceProperties();
        properties.setUrl("jdbc:h2:mem:baobab_load_" + id.replace("-", "") + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        assertDoesNotThrow(() -> LoadTestSafety.validate(environment, properties));
        environment.setProperty("baobab.files.root-path", ".baobab/files");
        assertThrows(IllegalStateException.class, () -> LoadTestSafety.validate(environment, properties));
    }
}
