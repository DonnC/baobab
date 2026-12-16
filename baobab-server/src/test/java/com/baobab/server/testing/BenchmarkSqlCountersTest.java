package com.baobab.server.testing;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BenchmarkSqlCountersTest {
    @Test void aPoolIsCountedOnceThoughAnotherDataSourceWrapsIt() {
        var counters = BenchmarkSqlCounters.benchmarkDataSourceInstrumentation();
        var pool = new DriverManagerDataSource("jdbc:h2:mem:benchmark_counters", "sa", "");
        var lazy = new LazyConnectionDataSourceProxy(pool);
        assertNotSame(pool, counters.postProcessAfterInitialization(pool, "pool"));
        assertSame(lazy, counters.postProcessAfterInitialization(lazy, "lazy"));
    }

    @Test void countsActualExecutionsAndBatchAffectedRowsWithoutChangingResults() {
        var jdbc = new JdbcTemplate(BenchmarkSqlCounters.instrument(new DriverManagerDataSource(
                "jdbc:h2:mem:benchmark_counters;DB_CLOSE_DELAY=-1", "sa", "")));
        jdbc.execute("CREATE TABLE IF NOT EXISTS counters (id INTEGER PRIMARY KEY)");
        var before = BenchmarkSqlCounters.snapshot();
        jdbc.update("INSERT INTO counters VALUES (?)", 1);
        jdbc.batchUpdate("INSERT INTO counters VALUES (?)", List.of(new Object[]{2}, new Object[]{3}));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM counters", Integer.class));
        var after = BenchmarkSqlCounters.snapshot();
        assertEquals(3, after.get("executionAttempts") - before.get("executionAttempts"));
        assertEquals(1, after.get("batchExecutions") - before.get("batchExecutions"));
        assertEquals(3, after.get("jdbcAffectedRows") - before.get("jdbcAffectedRows"));
    }
}
