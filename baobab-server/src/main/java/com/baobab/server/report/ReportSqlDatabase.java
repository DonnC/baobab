package com.baobab.server.report;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.ReadOnlySql;
import com.baobab.core.security.BaobabSecretKeys;
import com.baobab.core.security.TenantContext;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Where SQL reports run. A report's SQL is written by a person, so the database itself, not Baobab's wrapper, decides
 * what it may read:
 * <ul>
 *   <li>On PostgreSQL each workspace has its own login role, named only by a hash of the database and workspace. It is
 *   not a superuser and belongs to the {@code baobab_reports} group. The group may read document tables ({@code tab...})
 *   but not Baobab's own tables (credentials, sessions, files), and not secret columns (Secret fields, columns whose
 *   names say password, secret, token, key or hash, and the extra-data column of a type holding a stored secret). Every
 *   such table has one shared row-level policy, {@code baobab_report}: a row is visible only when its {@code tenant_id}
 *   is the one {@code baobab_report_login} gives the current login. Each report runs in a read-only transaction with a
 *   statement timeout, and advisory locks are let go before the connection is reused.</li>
 *   <li>On H2, used for development only, reports run on Baobab's own connection, kept to the workspace by selecting
 *   {@code tenant_id}.</li>
 * </ul>
 * Setup never runs inside another transaction: it uses its own connection, waits at most two seconds for a table lock,
 * and on each table turns row-level security on and adds the policy before granting, all in one transaction, so a
 * table is never readable without its policy. A new workspace is one {@code CREATE ROLE} and one row; a new table or
 * column is set up the first time a report is refused it (the report then runs again). Making logins needs
 * {@code CREATEROLE}; without it SQL reports are refused with a message saying so. Each workspace has its own small
 * pool and all report connections together are capped, so SQL reports can't take the connections pages use.
 */
@Slf4j
@Component
public class ReportSqlDatabase {
    static final String GROUP = "baobab_reports";
    static final String POLICY = "baobab_report";
    static final String LOGINS = "baobab_report_login";
    /** The advisory lock every server takes while setting up, so two servers never change the same grants at once. */
    private static final long SETUP_LOCK = 0x62616F6272707431L;
    private static final Duration RECHECK = Duration.ofMinutes(10);
    private static final java.util.regex.Pattern SECRET_NAME =
            java.util.regex.Pattern.compile("password|secret|token|api_key|private_key|_hash$|^hash$");

    private final BaobabDB db;
    private final BaobabSqlDialect dialect;
    private final ObjectProvider<JdbcTemplate> main;
    private final ObjectProvider<HikariDataSource> mainPool;
    private final ObjectProvider<BResourceRegistry> registry;
    private final ObjectProvider<BaobabSecretKeys> keys;
    private final int connectionsPerWorkspace;
    private final Semaphore connections;
    private final Map<String, HikariDataSource> pools = new ConcurrentHashMap<>();
    /** Workspaces whose login and row are committed, with their role. Set only after the setup commits. */
    private final Map<String, String> ready = new ConcurrentHashMap<>();
    private volatile Instant tablesChecked;
    private volatile String database;

    public ReportSqlDatabase(BaobabDB db, ObjectProvider<JdbcTemplate> main,
            @Qualifier("baobabConnectionPool") ObjectProvider<HikariDataSource> mainPool,
            ObjectProvider<BResourceRegistry> registry, ObjectProvider<BaobabSecretKeys> keys,
            @Value("${baobab.reports.sql.connections-per-workspace:3}") int connectionsPerWorkspace,
            @Value("${baobab.reports.sql.max-connections:20}") int maxConnections) {
        this.db = db;
        this.dialect = db.sqlDialect();
        this.main = main;
        this.mainPool = mainPool;
        this.registry = registry;
        this.keys = keys;
        this.connectionsPerWorkspace = Math.max(1, Math.min(10, connectionsPerWorkspace));
        this.connections = new Semaphore(Math.max(1, maxConnections));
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

    /** A document table's name as this database needs it in SQL: quoted on PostgreSQL, where it keeps its capitals. */
    String table(String name) {
        return dialect.tableName(name);
    }

    /** Whether SQL reports here run under the database's own isolation (PostgreSQL) rather than Baobab's wrapper (H2). */
    boolean isolated() {
        return dialect == BaobabSqlDialect.POSTGRESQL;
    }

    /**
     * After a start, brings tables made or changed while Baobab was stopped under the report policy, away from any
     * request. Only where SQL reports were used before (the group exists), so a database without them is untouched.
     */
    @EventListener(ApplicationReadyEvent.class)
    void secureOnStart() {
        if (!isolated()) return;
        CompletableFuture.runAsync(() -> {
            try {
                if (Boolean.TRUE.equals(jdbc().queryForObject("SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = ?)", Boolean.class, GROUP))) {
                    secureTables(true);
                }
            } catch (RuntimeException failed) {
                log.warn("Could not check SQL report access after the start: {}", failed.getMessage());
            }
        });
    }

    private interface Work {
        void run(PreparedStatement statement) throws SQLException;
    }

    private void run(String sql, List<Object> parameters, int timeoutSeconds, int fetchSize, Work work) {
        String tenant = TenantContext.requireTenantId();
        String role = login(tenant);
        secureTables(false);
        try {
            attempt(tenant, role, sql, parameters, timeoutSeconds, fetchSize, work);
        } catch (SQLException failed) {
            if ("42501".equals(failed.getSQLState())) {
                // A table or column made since the last setup: set it up, away from this request's work, and try once more.
                secureTables(true);
                try {
                    attempt(tenant, role, sql, parameters, timeoutSeconds, fetchSize, work);
                    return;
                } catch (SQLException again) {
                    throw refused(again);
                }
            }
            throw refused(failed);
        }
    }

    private void attempt(String tenant, String role, String sql, List<Object> parameters, int timeoutSeconds, int fetchSize, Work work)
            throws SQLException {
        boolean admitted;
        try {
            admitted = connections.tryAcquire(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            admitted = false;
        }
        if (!admitted) throw new BaobabConflictException("Too many SQL reports are running. Try again in a moment.");
        try {
            HikariDataSource pool = pools.computeIfAbsent(tenant, key -> pool(role));
            Connection connection;
            try {
                connection = pool.getConnection();
            } catch (SQLException busy) {
                if ("28P01".equals(busy.getSQLState()) || String.valueOf(busy.getMessage()).contains("password authentication failed")) {
                    // Another server, or a new site key, set the password last: set it from this server's key and retry.
                    resetPassword(role);
                    connection = pool.getConnection();
                } else {
                    throw new BaobabConflictException("Too many reports are running in this workspace. Try again in a moment.", busy);
                }
            }
            try (Connection open = connection) {
                open.setAutoCommit(false);
                open.setReadOnly(true);
                try {
                    try (Statement setup = open.createStatement()) {
                        setup.execute("SET LOCAL statement_timeout = '" + Math.max(1, timeoutSeconds) + "s'");
                    }
                    try (PreparedStatement statement = open.prepareStatement(sql)) {
                        statement.setQueryTimeout(Math.max(1, timeoutSeconds));
                        if (fetchSize > 0) statement.setFetchSize(fetchSize);
                        for (int i = 0; i < parameters.size(); i++) statement.setObject(i + 1, dialect.jdbcValue(parameters.get(i)));
                        work.run(statement);
                    }
                } finally {
                    // End the report's transaction first: a failed statement aborts it, and nothing more runs in it.
                    open.rollback();
                    try (Statement release = open.createStatement()) {
                        release.execute("SELECT pg_advisory_unlock_all()");
                    } finally {
                        open.rollback();
                    }
                }
            }
        } finally {
            connections.release();
        }
    }

    /** The workspace's login, made with its row in its own committed transaction the first time it is needed. */
    private String login(String tenant) {
        String known = ready.get(tenant);
        if (known != null) return known;
        String role = role(tenant);
        setup(connection -> {
            try (Statement sql = connection.createStatement()) {
                boolean allowed = bool(connection, "SELECT rolsuper OR rolcreaterole FROM pg_roles WHERE rolname = current_user");
                boolean exists = bool(connection, "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = " + literal(role) + ")");
                boolean group = bool(connection, "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = " + literal(GROUP) + ")");
                if ((!exists || !group) && !allowed) {
                    throw new BaobabValidationException("SQL reports need their own database login for each workspace, and Baobab's "
                            + "database login may not create logins. Grant it CREATEROLE (ALTER ROLE <login> CREATEROLE) or turn SQL reports off.");
                }
                if (!group) sql.execute("CREATE ROLE " + GROUP + " NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS");
                sql.execute("CREATE TABLE IF NOT EXISTS " + LOGINS + " (role_name name PRIMARY KEY, tenant_id varchar(255) NOT NULL)");
                sql.execute("ALTER TABLE " + LOGINS + " ENABLE ROW LEVEL SECURITY");
                if (!bool(connection, "SELECT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = current_schema() AND tablename = "
                        + literal(LOGINS) + " AND policyname = " + literal(POLICY) + ")")) {
                    sql.execute("CREATE POLICY " + POLICY + " ON " + LOGINS + " FOR SELECT TO " + GROUP + " USING (role_name = current_user)");
                }
                if (!bool(connection, "SELECT has_table_privilege(" + literal(GROUP) + ", " + literal(LOGINS) + ", 'SELECT')")) {
                    sql.execute("GRANT SELECT ON " + LOGINS + " TO " + GROUP);
                }
                if (!exists) {
                    // A SCRAM verifier, never the password itself, so statement logs and monitoring don't hold it.
                    sql.execute("CREATE ROLE " + role + " LOGIN PASSWORD " + literal(verifier(role))
                            + " NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS IN ROLE " + GROUP);
                    sql.execute("ALTER ROLE " + role + " SET statement_timeout = '30s'");
                    sql.execute("ALTER ROLE " + role + " SET default_transaction_read_only = on");
                    sql.execute("ALTER ROLE " + role + " SET idle_in_transaction_session_timeout = '60s'");
                    log.info("Made a database login for SQL reports in workspace {}", tenant);
                }
                try (PreparedStatement row = connection.prepareStatement("INSERT INTO " + LOGINS + " (role_name, tenant_id) VALUES (?, ?) "
                        + "ON CONFLICT (role_name) DO UPDATE SET tenant_id = EXCLUDED.tenant_id")) {
                    row.setString(1, role);
                    row.setString(2, tenant);
                    row.executeUpdate();
                }
                if (!bool(connection, "SELECT has_database_privilege(" + literal(GROUP) + ", current_database(), 'CONNECT')")) {
                    sql.execute("GRANT CONNECT ON DATABASE " + identifier(string(connection, "SELECT current_database()")) + " TO " + GROUP);
                }
                if (!bool(connection, "SELECT has_schema_privilege(" + literal(GROUP) + ", current_schema(), 'USAGE')")) {
                    sql.execute("GRANT USAGE ON SCHEMA " + identifier(string(connection, "SELECT current_schema()")) + " TO " + GROUP);
                }
            }
        });
        ready.put(tenant, role);
        return role;
    }

    /**
     * Puts every document table under the shared policy and grants its readable columns, one table per transaction:
     * row-level security, then the policy, then the grant, so a table is never granted without its policy. A table
     * whose lock is not free within two seconds is left for the next time.
     */
    private void secureTables(boolean force) {
        Instant last = tablesChecked;
        if (!force && last != null && last.plus(RECHECK).isAfter(Instant.now())) return;
        Map<String, Set<String>> hidden = hiddenColumns();
        List<String> tables = new ArrayList<>();
        setup(connection -> {
            try (Statement sql = connection.createStatement(); ResultSet rs = sql.executeQuery("""
                    SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE n.nspname = current_schema() AND c.relkind IN ('r', 'p') AND c.relname LIKE 'tab%'
                      AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped)
                    """)) {
                while (rs.next()) tables.add(rs.getString(1));
            }
        });
        boolean complete = true;
        for (String table : tables) {
            try {
                setup(connection -> secureTable(connection, table, hidden.getOrDefault(table.toLowerCase(Locale.ROOT), Set.of())));
            } catch (RuntimeException busy) {
                complete = false;
                log.info("SQL report access for {} is left for later: {}", table, busy.getMessage());
            }
        }
        if (complete) {
            dropOldLogins();
            tablesChecked = Instant.now();
        }
    }

    private void secureTable(Connection connection, String table, Set<String> hidden) throws SQLException {
        String name = identifier(table);
        boolean whole;
        boolean secured;
        try (PreparedStatement state = connection.prepareStatement("""
                SELECT c.relrowsecurity, has_table_privilege(?, c.oid, 'SELECT')
                FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname = current_schema() AND c.relname = ?
                """)) {
            state.setString(1, GROUP);
            state.setString(2, table);
            try (ResultSet rs = state.executeQuery()) {
                if (!rs.next()) return;
                secured = rs.getBoolean(1);
                whole = rs.getBoolean(2);
            }
        }
        boolean policed = false;
        List<String> old = new ArrayList<>();
        try (PreparedStatement policies = connection.prepareStatement(
                "SELECT policyname FROM pg_policies WHERE schemaname = current_schema() AND tablename = ? AND policyname LIKE 'baobab_report%'")) {
            policies.setString(1, table);
            try (ResultSet rs = policies.executeQuery()) {
                while (rs.next()) {
                    if (POLICY.equals(rs.getString(1))) policed = true;
                    else old.add(rs.getString(1));
                }
            }
        }
        List<String> readable = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> secretGranted = new ArrayList<>();
        try (PreparedStatement columns = connection.prepareStatement("""
                SELECT a.attname, has_column_privilege(?, a.attrelid, a.attnum, 'SELECT')
                FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = current_schema() AND c.relname = ? AND a.attnum > 0 AND NOT a.attisdropped
                """)) {
            columns.setString(1, GROUP);
            columns.setString(2, table);
            try (ResultSet rs = columns.executeQuery()) {
                while (rs.next()) {
                    String column = rs.getString(1);
                    String lower = column.toLowerCase(Locale.ROOT);
                    if (hidden.contains(lower) || SECRET_NAME.matcher(lower).find()) {
                        if (rs.getBoolean(2)) secretGranted.add(column);
                    } else {
                        readable.add(column);
                        if (!rs.getBoolean(2)) missing.add(column);
                    }
                }
            }
        }
        if (secured && policed && old.isEmpty() && !whole && missing.isEmpty() && secretGranted.isEmpty()) return;
        try (Statement sql = connection.createStatement()) {
            if (!secured) sql.execute("ALTER TABLE " + name + " ENABLE ROW LEVEL SECURITY");
            if (!policed) {
                sql.execute("CREATE POLICY " + POLICY + " ON " + name + " FOR SELECT TO " + GROUP
                        + " USING (tenant_id = (SELECT l.tenant_id FROM " + LOGINS + " l WHERE l.role_name = current_user))");
            }
            for (String policy : old) sql.execute("DROP POLICY " + identifier(policy) + " ON " + name);
            if (whole) {
                // Granted whole before secret columns were kept out: grant column by column instead.
                sql.execute("REVOKE SELECT ON " + name + " FROM " + GROUP);
                missing = readable;
            } else if (!secretGranted.isEmpty()) {
                sql.execute("REVOKE SELECT (" + columnList(secretGranted) + ") ON " + name + " FROM " + GROUP);
            }
            if (!missing.isEmpty()) sql.execute("GRANT SELECT (" + columnList(missing) + ") ON " + name + " TO " + GROUP);
        }
    }

    private static String columnList(List<String> columns) {
        return String.join(", ", columns.stream().map(ReportSqlDatabase::identifier).toList());
    }

    /** Columns of each table no report may read: Secret fields, and the extra-data column of a type keeping one there. */
    private Map<String, Set<String>> hiddenColumns() {
        Map<String, Set<String>> hidden = new java.util.HashMap<>();
        BResourceRegistry definitions = registry.getIfAvailable();
        if (definitions == null) return hidden;
        definitions.listAll().forEach(definition -> {
            if (definition.tableName() == null) return;
            Set<String> columns = new HashSet<>();
            definition.fields().forEach(field -> {
                if (field.fieldtype() != BFieldType.SECRET) return;
                if (field.storage() == FieldStorage.JSONB) columns.add("additional_data");
                else columns.add(field.fieldname().toLowerCase(Locale.ROOT));
            });
            // A person's extra data holds credentials (connected apps' secret hashes), whatever its fields say.
            if ("User".equals(definition.resourceName())) columns.add("additional_data");
            if (!columns.isEmpty()) hidden.put(definition.tableName().toLowerCase(Locale.ROOT), columns);
        });
        return hidden;
    }

    /** Logins of the earlier design (named with the workspace, one policy each); their policies are gone by now. */
    private void dropOldLogins() {
        try {
            JdbcTemplate jdbc = jdbc();
            List<String> old = jdbc.queryForList("""
                    SELECT r.rolname FROM pg_roles r JOIN pg_auth_members m ON m.member = r.oid JOIN pg_roles g ON g.oid = m.roleid
                    WHERE g.rolname = ? AND r.rolname ~ '^baobab_report_.+_[0-9a-f]{10}$'
                    """, String.class, GROUP);
            for (String role : old) {
                try {
                    jdbc.execute("DROP ROLE " + identifier(role));
                } catch (RuntimeException inUse) {
                    log.debug("Could not drop the old report login {}: {}", role, inUse.getMessage());
                }
            }
        } catch (RuntimeException failed) {
            log.debug("Could not look for old report logins: {}", failed.getMessage());
        }
    }

    private interface Setup {
        void run(Connection connection) throws SQLException;
    }

    /**
     * Runs setup on its own connection and transaction, never the caller's, waiting at most two seconds for any lock,
     * under the advisory lock every server takes for setup. Committed when it returns.
     */
    private void setup(Setup work) {
        HikariDataSource source = mainPool.getIfAvailable();
        if (source == null) throw new BaobabConfigurationException("SQL reports need Baobab's database connection settings.");
        try (Connection connection = source.getConnection()) {
            boolean auto = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                try (Statement sql = connection.createStatement()) {
                    sql.execute("SET LOCAL lock_timeout = '2s'");
                    sql.execute("SELECT pg_advisory_xact_lock(" + SETUP_LOCK + ")");
                }
                work.run(connection);
                connection.commit();
            } catch (SQLException | RuntimeException failed) {
                connection.rollback();
                throw failed;
            } finally {
                connection.setAutoCommit(auto);
            }
        } catch (SQLException failed) {
            if ("55P03".equals(failed.getSQLState())) {
                throw new BaobabConflictException("The database is busy setting up SQL reports. Try again in a moment.", failed);
            }
            throw new BaobabConfigurationException("Could not set up SQL reports: " + failed.getMessage(), failed);
        }
    }

    private static boolean bool(Connection connection, String query) throws SQLException {
        try (Statement sql = connection.createStatement(); ResultSet rs = sql.executeQuery(query)) {
            return rs.next() && rs.getBoolean(1);
        }
    }

    private static String string(Connection connection, String query) throws SQLException {
        try (Statement sql = connection.createStatement(); ResultSet rs = sql.executeQuery(query)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static BaobabValidationException refused(SQLException failed) {
        String reason = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage().lines().findFirst().orElse("");
        if ("42501".equals(failed.getSQLState())) {
            return new BaobabValidationException("The report may only read document tables, and not their secret columns: " + reason);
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

    private void resetPassword(String role) {
        setup(connection -> {
            try (Statement sql = connection.createStatement()) {
                sql.execute("ALTER ROLE " + role + " PASSWORD " + literal(verifier(role)));
            }
        });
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

    /**
     * The workspace's role name: a hash of the database and the workspace only, so reports listing logins learn no
     * workspace names, and two databases on one server never share a login.
     */
    String role(String tenant) {
        String name = database;
        if (name == null) name = database = jdbc().queryForObject("SELECT current_database()", String.class);
        return "baobab_report_" + HexFormat.of().formatHex(sha256((name + "|" + tenant).getBytes(StandardCharsets.UTF_8))).substring(0, 24);
    }

    /** Worked out from the site key (or, without one, the database password), so nothing new is stored and servers agree. */
    private String password(String role) {
        BaobabSecretKeys siteKeys = keys.getIfAvailable();
        byte[] secret = siteKeys == null ? null : siteKeys.current().map(BaobabSecretKeys.Key::material).orElse(null);
        if (secret == null) {
            HikariDataSource source = mainPool.getIfAvailable();
            secret = String.valueOf(source == null ? "" : source.getPassword()).getBytes(StandardCharsets.UTF_8);
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update("baobab-reports|".getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(role.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception failed) {
            throw new IllegalStateException("Could not work out the report login's password", failed);
        }
    }

    private String verifier(String role) {
        return org.postgresql.util.PasswordUtil.encodeScramSha256(password(role).toCharArray());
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
