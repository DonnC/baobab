package com.baobab.server.persistence;

import com.baobab.server.imports.ImportPostgresIntegrationTest;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Developer-run on PostgreSQL, which refuses text for a date column where H2 converts it. */
@EnabledIfEnvironmentVariable(named = "BAOBAB_IMPORT_TEST_URL", matches = "jdbc:postgresql:.*")
class TypedValuesPostgresIntegrationTest extends TypedValuesIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        ImportPostgresIntegrationTest.database(properties);
    }
}
