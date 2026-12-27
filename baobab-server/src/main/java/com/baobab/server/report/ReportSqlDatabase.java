package com.baobab.server.report;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.persistence.ReadOnlySql;
import com.baobab.core.security.TenantContext;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where SQL reports run. A report's SQL is written by a person, so the database itself, not Baobab's wrapper, decides
 * what it may read:
 * <ul>
 *   <li>On PostgreSQL each workspace has its own login role ({@code baobab_report_...}), made the first time one of its
 *   reports runs. It is not a superuser, may only read document tables ({@code tab...}) through the
 *   {@code baobab_reports} group, never Baobab's own tables (credentials, sessions, files), and row-level security
 *   keeps every table to that workspace's rows whatever the SQL says. It can't switch to another workspace's role:
 *   roles are not members of each other. Each report runs in a read-only transaction with a statement timeout, and
 *   advisory locks are let go before the connection is reused.</li>
 *   <li>On H2, used for development only, reports run on Baobab's own connection, kept to the workspace by selecting
 *   {@code tenant_id}.</li>
 * </ul>
 * Making the roles needs a database login allowed to create roles (a superuser, or {@code CREATEROLE}); without it
 * SQL reports are refused with a message saying so. Each workspace has its own small pool, so SQL reports can't take
 * the connections ordinary pages use.
 */
@Slf4j
@Component
public class ReportSqlDatabase {
    static final String GROUP = "baobab_reports";
    private static final Duration RECHECK = Duration.ofMinutes(5);

    private final BaobabDB db;
    private final BaobabSqlDialect dialect;
    private final ObjectProvider<JdbcTemplate> main;
    private final ObjectProvider<HikariDataSource> mainPool;
    private final int connectionsPerWorkspace;
    private final Map<String, HikariDataSource> pools = new ConcurrentHashMap<>();
    private final Map<String, Instant> checked = new ConcurrentHashMap<>();

    public ReportSqlDatabase(BaobabDB db, ObjectProvider<JdbcTemplate> main,
            @Qualifier("baobabConnectionPool") ObjectProvider<HikariDataSource> mainPool,
            @Value("${baobab.reports.sql.connections-per-workspace:3}") int connectionsPerWorkspace) {
        this.db = db;
        this.dialect = db.sqlDialect();
        this.main = main;
        this.mainPool = mainPool;
        this.connectionsPerWorkspace = Math.max(1, Math.min(10, connectionsPerWorkspace));
    }

    /** Reads one page ({@code limit} above 0) or every row of a report, handing each row to {@code rows}. */
    public void query(String sql, List<?> parameters, long offset, int limit, int timeoutSeconds, int fetchSize, RowCallbackHandler rows) {
        if (!isolated()) {
            db.tenantQuery(sql, parameters, offset, limit, timeoutSeconds, fetchSize, rows);
            return;
        }
        run(wrapped(sql) + (limit > 0 ? " LIMIT " + limit + " OFFSET " + Math.max(0, offset) : ""), withTenant(parameters), timeoutSeconds, fetchSize,
                statement -> {
                    try (ResultSet rs = statement.executeQuery()) {
                        while (rs.next()) rows.processRow(rs);
                    }
                });
    }

    /** How many rows the report has across every page. */
    public long count(String sql, List<?> parameters, int timeoutSeconds) {
        if (!isolated()) return db.tenantQueryCount(sql, parameters, timeoutSeconds);
        long[] count = {0};
        run("SELECT COUNT(*) FROM (" + wrapped(sql) + ") counted", withTenant(parameters), timeoutSeconds, 0, statement -> {
            try (ResultSet rs = statement.executeQuery()) {
                if (rs.next()) count[0] = rs.getLong(1);
            }
        });
        return count[0];
    }

    /** Has the database check the SQL without running it, as it is saved. */
    public void explain(String sql, List<?> parameters, int timeoutSeconds) {
        if (!isolated()) {
            db.tenantExplain(sql, parameters, timeoutSeconds);
            return;
        }
        run("EXPLAIN " + wrapped(sql), withTenant(parameters), timeoutSeconds, 0, statement -> {
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    // The plan itself is not needed: planning without an error is the check.
                }
            }
        });
    }

    /** Whether SQL reports here run under the database's own isolation (PostgreSQL) rather than Baobab's wrapper (H2). */
    boolean isolated() {
        return dialect == BaobabSqlDialect.POSTGRESQL;
    }

    private interface Work {
        void run(PreparedStatement statement) throws SQLException;
    }

    private void run(String sql, List<Object> parameters, int timeoutSeconds, int fetchSize, Work work) {
        String tenant = TenantContext.requireTenantId();
        try {
            attempt(tenant, sql, parameters, timeoutSeconds, fetchSize, work);
        } catch (SQLException failed) {
            if ("42501".equals(failed.getSQLState())) {
                // A table made since the workspace's role was last set up: set it up again and try once more.
                checked.remove(tenant);
                try {
                    attempt(tenant, sql, parameters, timeoutSeconds, fetchSize, work);
                    return;
                } catch (SQLException again) {
                    throw refused(again);
                }
            }
            throw refused(failed);
        }
    }

    private void attempt(String tenant, String sql, List<Object> parameters, int timeoutSeconds, int fetchSize, Work work) throws SQLException {
        String role = prepare(tenant);
        HikariDataSource pool = pools.computeIfAbsent(tenant, key -> pool(role));
        Connection connection;
        try {
            connection = pool.getConnection();
        } catch (SQLException busy) {
            if ("28P01".equals(busy.getSQLState()) || String.valueOf(busy.getMessage()).contains("password authentication failed")) {
                resetPassword(role);
                connection = pool.getConnection();
            } else {
                throw new BaobabConflictException("Too many reports are running in this workspace. Try again in a moment.", busy);
            }
        }
        try (Connection open = connection) {
            open.setAutoCommit(false);
            open.setReadOnly(true);
            try (Statement setup = open.createStatement()) {
                setup.execute("SET LOCAL statement_timeout = '" + Math.max(1, timeoutSeconds) + "s'");
            }
            try (PreparedStatement statement = open.prepareStatement(sql)) {
                statement.setQueryTimeout(Math.max(1, timeoutSeconds));
                if (fetchSize > 0) statement.setFetchSize(fetchSize);
                for (int i = 0; i < parameters.size(); i++) statement.setObject(i + 1, dialect.jdbcValue(parameters.get(i)));
                work.run(statement);
            } finally {
                try (Statement release = open.createStatement()) {
                    release.execute("SELECT pg_advisory_unlock_all()");
                } catch (SQLException ignored) {
                    // A failed statement aborts the transaction; the rollback below ends it and its transaction locks.
                }
                open.rollback();
            }
        }
    }

    private static BaobabValidationException refused(SQLException failed) {
        String reason = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage().lines().findFirst().orElse("");
        if ("42501".equals(failed.getSQLState())) {
            return new BaobabValidationException("The report may only read document tables: " + reason);
        }
        if ("57014".equals(failed.getSQLState())) {
            return new BaobabValidationException("The report took too long and was stopped. Narrow it or add filters.");
        }
        return new BaobabValidationException("The report's SQL failed: " + reason);
    }

    private List<Object> withTenant(List<?> parameters) {
        List<Object> all = new ArrayList<>(parameters);
        all.add(TenantContext.requireTenantId());
        return all;
    }

    private static String wrapped(String sql) {
        ReadOnlySql.requireReadOnly(sql);
        if (!sql.toLowerCase(Locale.ROOT).contains("tenant_id")) {
            throw new BaobabValidationException("The SQL must select tenant_id, so only this workspace's rows are read.");
        }
        String trimmed = sql.strip();
        if (trimmed.endsWith(";")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        // The database keeps the rows to the workspace; the filter keeps H2 and PostgreSQL reports written the same way.
        return "SELECT * FROM (" + trimmed + "\n) baobab_raw WHERE tenant_id = ?";
    }

    /** The workspace's role, made and given read access to every document table if that hasn't been done lately. */
    private String prepare(String tenant) {
        String role = role(tenant);
        Instant last = checked.get(tenant);
        if (last != null && last.plus(RECHECK).isAfter(Instant.now())) return role;
        synchronized (this) {
            JdbcTemplate jdbc = jdbc();
            Boolean allowed = jdbc.queryForObject("SELECT rolsuper OR rolcreaterole FROM pg_roles WHERE rolname = current_user", Boolean.class);
            boolean exists = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = ?)", Boolean.class, role));
            if (!exists && !Boolean.TRUE.equals(allowed)) {
                throw new BaobabConfigurationException("SQL reports need their own database login for each workspace, and Baobab's "
                        + "database login may not create logins. Grant it CREATEROLE (ALTER ROLE <login> CREATEROLE) or turn SQL reports off.");
            }
            if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = ?)", Boolean.class, GROUP))) {
                jdbc.execute("CREATE ROLE " + GROUP + " NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS");
            }
            if (!exists) {
                jdbc.execute("CREATE ROLE " + role + " LOGIN PASSWORD " + literal(password(role))
                        + " NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS IN ROLE " + GROUP);
                jdbc.execute("ALTER ROLE " + role + " SET statement_timeout = '30s'");
                jdbc.execute("ALTER ROLE " + role + " SET default_transaction_read_only = on");
                jdbc.execute("ALTER ROLE " + role + " SET idle_in_transaction_session_timeout = '60s'");
                log.info("Made the database login {} for SQL reports in workspace {}", role, tenant);
            }
            String database = jdbc.queryForObject("SELECT current_database()", String.class);
            jdbc.execute("GRANT CONNECT ON DATABASE " + identifier(database) + " TO " + GROUP);
            jdbc.execute("GRANT USAGE ON SCHEMA " + identifier(jdbc.queryForObject("SELECT current_schema()", String.class)) + " TO " + GROUP);
            List<Map<String, Object>> tables = jdbc.queryForList("""
                    SELECT c.relname AS name, c.relrowsecurity AS secured,
                           has_table_privilege(?, c.oid, 'SELECT') AS granted,
                           EXISTS (SELECT 1 FROM pg_policies p WHERE p.schemaname = n.nspname AND p.tablename = c.relname AND p.policyname = ?) AS policed
                    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE n.nspname = current_schema() AND c.relkind IN ('r', 'p') AND c.relname LIKE 'tab%'
                      AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped)
                    """, GROUP, role);
            Set<String> done = new HashSet<>();
            for (Map<String, Object> table : tables) {
                String name = identifier(String.valueOf(table.get("name")));
                if (!Boolean.TRUE.equals(table.get("granted"))) jdbc.execute("GRANT SELECT ON " + name + " TO " + GROUP);
                if (!Boolean.TRUE.equals(table.get("secured"))) jdbc.execute("ALTER TABLE " + name + " ENABLE ROW LEVEL SECURITY");
                if (!Boolean.TRUE.equals(table.get("policed"))) {
                    jdbc.execute("CREATE POLICY " + role + " ON " + name + " FOR SELECT TO " + role + " USING (tenant_id = " + literal(tenant) + ")");
                }
                done.add(name);
            }
            checked.put(tenant, Instant.now());
            log.debug("SQL report access for workspace {} covers {} tables", tenant, done.size());
            return role;
        }
    }

    private void resetPassword(String role) {
        jdbc().execute("ALTER ROLE " + role + " PASSWORD " + literal(password(role)));
    }

    private HikariDataSource pool(String role) {
        HikariDataSource source = mainPool.getIfAvailable();
        if (source == null) throw new BaobabConfigurationException("SQL reports need Baobab's database connection settings.");
        HikariDataSource pool = new HikariDataSource();
        pool.setPoolName("BaobabReports-" + role);
        pool.setJdbcUrl(source.getJdbcUrl());
        if (source.getDriverClassName() != null) pool.setDriverClassName(source.getDriverClassName());
        pool.setUsername(role);
        pool.setPassword(password(role));
        pool.setMaximumPoolSize(connectionsPerWorkspace);
        pool.setMinimumIdle(0);
        pool.setIdleTimeout(60_000);
        pool.setMaxLifetime(600_000);
        pool.setConnectionTimeout(5_000);
        pool.setReadOnly(true);
        pool.setAutoCommit(false);
        return pool;
    }

    /** The workspace's role name: lower-case letters, digits and underscores, with a hash so similar names never meet. */
    static String role(String tenant) {
        String plain = tenant.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
        if (plain.length() > 30) plain = plain.substring(0, 30);
        String hash = HexFormat.of().formatHex(sha256(tenant.getBytes(StandardCharsets.UTF_8))).substring(0, 10);
        return "baobab_report_" + plain + "_" + hash;
    }

    /** Worked out from Baobab's own database password, so nothing new is stored and every server agrees. */
    private String password(String role) {
        HikariDataSource source = mainPool.getIfAvailable();
        String secret = (source == null ? "" : String.valueOf(source.getPassword())) + "|" + (source == null ? "" : source.getJdbcUrl());
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(("baobab-reports|" + secret).getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(role.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception failed) {
            throw new IllegalStateException("Could not work out the report login's password", failed);
        }
    }

    private JdbcTemplate jdbc() {
        JdbcTemplate jdbc = main.getIfAvailable();
        if (jdbc == null) throw new BaobabConfigurationException("SQL reports need Baobab's database.");
        return jdbc;
    }

    private static byte[] sha256(byte[] value) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(value);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private static String identifier(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    @PreDestroy
    void close() {
        pools.values().forEach(HikariDataSource::close);
        pools.clear();
    }
}
