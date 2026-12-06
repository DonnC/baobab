package com.baobab.server.imports;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@EnabledIfEnvironmentVariable(named="BAOBAB_IMPORT_TEST_URL",matches="jdbc:postgresql:.*")
class BackgroundJobQueuePostgresIntegrationTest extends BackgroundJobQueueIntegrationTest {
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) { ImportPostgresIntegrationTest.database(registry); }
}
