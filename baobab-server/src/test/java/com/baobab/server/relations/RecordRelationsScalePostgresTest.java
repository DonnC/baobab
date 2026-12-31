package com.baobab.server.relations;

import com.baobab.server.imports.ImportPostgresIntegrationTest;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The same measurement on an owned PostgreSQL database, as the other PostgreSQL tests run. */
@EnabledIfEnvironmentVariable(named = "BAOBAB_IMPORT_TEST_URL", matches = "jdbc:postgresql:.*")
class RecordRelationsScalePostgresTest extends RecordRelationsScaleTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        ImportPostgresIntegrationTest.database(properties);
    }
}
