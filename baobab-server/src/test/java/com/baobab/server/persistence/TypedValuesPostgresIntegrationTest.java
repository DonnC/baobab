package com.baobab.server.persistence;

import com.baobab.server.imports.ImportPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Developer-run on PostgreSQL, which refuses text for a date column where H2 converts it. */
@EnabledIfEnvironmentVariable(named = "BAOBAB_IMPORT_TEST_URL", matches = "jdbc:postgresql:.*")
class TypedValuesPostgresIntegrationTest extends TypedValuesIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        ImportPostgresIntegrationTest.database(properties);
    }

    @Test
    void aLockIsJudgedByItsAgeInUtcWhateverTheSessionZone() {
        var jdbc = new JdbcTemplate(dataSource);
        try {
            // A server east of UTC stamps local time in its own session; stamps here are UTC, compared on the database clock.
            jdbc.update("UPDATE databasechangeloglock SET locked = TRUE, lockedby = 'busy', lockgranted = (now() AT TIME ZONE 'UTC') - interval '5 minutes'");
            migrations.releaseStaleLock(30);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM databasechangeloglock WHERE locked = TRUE", Integer.class)).isOne();
            jdbc.update("UPDATE databasechangeloglock SET locked = TRUE, lockedby = 'gone', lockgranted = (now() AT TIME ZONE 'UTC') - interval '45 minutes'");
            migrations.releaseStaleLock(30);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM databasechangeloglock WHERE locked = TRUE", Integer.class)).isZero();
        } finally {
            jdbc.update("UPDATE databasechangeloglock SET locked = FALSE, lockedby = NULL, lockgranted = NULL");
        }
    }
}
