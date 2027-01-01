package com.baobab.server.imports;

import com.baobab.core.exception.BaobabConfigurationException;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Developer-run through baobab test import --database postgres, which owns an isolated container. */
@EnabledIfEnvironmentVariable(named="BAOBAB_IMPORT_TEST_URL",matches="jdbc:postgresql:.*")
public class ImportPostgresIntegrationTest extends ImportIntegrationTest {
    @DynamicPropertySource public static void database(DynamicPropertyRegistry properties) {
        String url=System.getenv("BAOBAB_IMPORT_TEST_URL");
        if(url==null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/baobab_load_[a-f0-9]+"))
            throw new BaobabConfigurationException("Import tests require an owned loopback PostgreSQL database");
        properties.add("baobab.datasource.url",()->url);
        properties.add("baobab.datasource.username",()->"baobab_test");
        properties.add("baobab.datasource.password",()->System.getenv("BAOBAB_TEST_DB_PASSWORD"));
        properties.add("baobab.datasource.driver-class-name",()->"org.postgresql.Driver");
    }
}
