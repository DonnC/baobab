package com.baobab.server.sharing;

import com.baobab.server.imports.ImportPostgresIntegrationTest;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Developer-run through baobab test import --database postgres, which owns an isolated container. */
@EnabledIfEnvironmentVariable(named = "BAOBAB_IMPORT_TEST_URL", matches = "jdbc:postgresql:.*")
class RecordSharingPostgresIntegrationTest extends RecordSharingIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        ImportPostgresIntegrationTest.database(properties);
    }
}
