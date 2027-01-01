package com.baobab.core.tools;

import java.sql.SQLException;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.sql.DriverManager;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeDatabaseProbeTest {
    @Test void capturesMonotonicNamingCountersSeparatelyFromStableScope() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:naming_probe")) {
            connection.createStatement().execute("CREATE TABLE tabNamingSequence(tenant_id VARCHAR, resource_name VARCHAR, resolved_prefix VARCHAR, digits INT, next_value BIGINT, modified_at TIMESTAMP)");
            connection.createStatement().execute("INSERT INTO tabNamingSequence VALUES('default', 'Project', 'P-', 4, 1, CURRENT_TIMESTAMP)");
            var before = RuntimeDatabaseProbe.capture(connection, null).path("tables").path("PUBLIC.TABNAMINGSEQUENCE");
            connection.createStatement().execute("UPDATE tabNamingSequence SET next_value=2, modified_at=DATEADD('SECOND', 1, modified_at)");
            var after = RuntimeDatabaseProbe.capture(connection, null).path("tables").path("PUBLIC.TABNAMINGSEQUENCE");
            assertEquals(before.path("rows"), after.path("rows"));
            assertEquals(1, before.path("counters").values().iterator().next().asLong(0));
            assertEquals(2, after.path("counters").values().iterator().next().asLong(0));
        }
    }
    @Test void excludesH2PostgresCompatibilityCatalog() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:pg_catalog_probe;MODE=PostgreSQL")) {
            connection.createStatement().execute("CREATE TABLE preserved(id INT PRIMARY KEY)");
            var snapshot = RuntimeDatabaseProbe.capture(connection, null);
            assertTrue(snapshot.path("tables").has("PUBLIC.PRESERVED"));
            assertEquals(1, snapshot.path("tables").size());
        }
    }
    @Test void capturesExistingRowsAndRestrictsCandidateToBaselineTables() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:probe;DB_CLOSE_DELAY=-1")) {
            connection.createStatement().execute("CREATE TABLE request(id INT PRIMARY KEY, label VARCHAR)");
            connection.createStatement().execute("INSERT INTO request VALUES(1, 'keep')");
            var before = RuntimeDatabaseProbe.capture(connection, null);
            connection.createStatement().execute("CREATE TABLE app_task(id INT)");
            connection.createStatement().execute("INSERT INTO app_task VALUES(2)");
            assertEquals(before, RuntimeDatabaseProbe.capture(connection, before));
            connection.createStatement().execute("UPDATE request SET label='changed'");
            assertNotEquals(before, RuntimeDatabaseProbe.capture(connection, before));
        }
    }
    @Test void refusesMissingBaselineTable() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:missing")) {
            connection.createStatement().execute("CREATE TABLE existing(id INT)");
            var before = RuntimeDatabaseProbe.capture(connection, null);
            connection.createStatement().execute("DROP TABLE existing");
            assertThrows(SQLException.class, () -> RuntimeDatabaseProbe.capture(connection, before));
        }
    }
    @Test void capturesLowerCaseDatabaseSchema() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:lower;DATABASE_TO_LOWER=TRUE")) {
            connection.createStatement().execute("CREATE TABLE preserved(id INT PRIMARY KEY)");
            connection.createStatement().execute("INSERT INTO preserved VALUES(1)");
            var snapshot = RuntimeDatabaseProbe.capture(connection, null);
            assertTrue(snapshot.path("tables").has("public.preserved"));
            assertEquals(1, snapshot.path("tables").path("public.preserved").path("rows").size());
        }
    }
}
