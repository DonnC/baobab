package com.baobab.server.report;

import com.baobab.core.async.AsyncRun;
import com.baobab.core.async.BaobabAsync;
import com.baobab.core.exception.BaobabAsyncException;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.util.PasswordUtil;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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
 * Setup never runs inside another transaction: it uses its own connection, waits at most half a second for a table lock,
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
    /** How often tables are checked again in the background while SQL reports are used; a check finding nothing to do is one query. */
    private static final Duration RECHECK = Duration.ofMinutes(2);
    /** When a table could not be set up (its lock was busy), how soon it is tried again. */
    private static final Duration RETRY = Duration.ofSeconds(30);
    /** Column names that hold secrets. "token" alone, so token counts such as input_tokens stay readable. */
    private static final Pattern SECRET_NAME =
            Pattern.compile("password|secret|token(?!s)|api_key|private_key|_hash$|^hash$");
    /** A built-in function that writes to the database's write-ahead log without limit, even in a read-only transaction. */
    private static final List<String> WAL_WRITERS = List.of("pg_logical_emit_message(boolean,text,text,boolean)",
            "pg_logical_emit_message(boolean,text,bytea,boolean)", "pg_logical_emit_message(boolean,text,text)",
            "pg_logical_emit_message(boolean,text,bytea)");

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
    /** One pass over the tables at a time on this server; servers take turns through an advisory lock. */
    private final AtomicBoolean securing = new AtomicBoolean();
    /** When each workspace's pool was last used, so the least recently used idle pool is closed first. */
    private final Map<String, Long> lastUsed = new ConcurrentHashMap<>();
    private final int maxConnections;
    /** The login's limit in the database, shared by every server; at least one server's connections. */
    private final int loginConnectionLimit;
    /** Setup's own small pool, so setup never waits for a connection a save or page is holding (S1). */
    private volatile HikariDataSource setupPool;
    /** Tables another reader held the lock on: not tried again before this, so refused reports don't queue readers (S2). */
    private final Map<String, Instant> leftUntil = new ConcurrentHashMap<>();
    /** A pass stops after this many tables whose locks were held, so one held database never makes a pass slow. */
    private static final int BUSY_TABLES_PER_PASS = 3;
    private volatile boolean sharedReady;
    private volatile boolean walWarned;

    public ReportSqlDatabase(BaobabDB db, ObjectProvider<JdbcTemplate> main,
            @Qualifier("baobabConnectionPool") ObjectProvider<HikariDataSource> mainPool,
            ObjectProvider<BResourceRegistry> registry, ObjectProvider<BaobabSecretKeys> keys,
            @Value("${baobab.reports.sql.connections-per-workspace:3}") int connectionsPerWorkspace,
            @Value("${baobab.reports.sql.max-connections:20}") int maxConnections,
            @Value("${baobab.reports.sql.login-connection-limit:10}") int loginConnectionLimit) {
        this.db = db;
        this.dialect = db.sqlDialect();
        this.main = main;
        this.mainPool = mainPool;
        this.registry = registry;
        this.keys = keys;
        this.connectionsPerWorkspace = Math.max(1, Math.min(10, connectionsPerWorkspace));
        this.maxConnections = Math.max(1, maxConnections);
        this.connections = new Semaphore(this.maxConnections);
        this.loginConnectionLimit = Math.max(this.connectionsPerWorkspace, Math.min(100, loginConnectionLimit));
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
     * After a start, brings the shared login table and every document table under the report policy, away from any
     * request: tables made or changed while Baobab was stopped, and grants left by an earlier version. Only where SQL
     * reports were used before (the group exists), so a database without them is untouched.
     */
    @EventListener(ApplicationReadyEvent.class)
    void secureOnStart() {
        if (!isolated()) return;
        async().background(() -> {
            try {
                if (Boolean.TRUE.equals(jdbc().queryForObject("SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = ?)", Boolean.class, GROUP))) {
                    ensureShared();
                    securePass(5);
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
        secureSoon();
        try {
            attempt(tenant, role, sql, parameters, timeoutSeconds, fetchSize, work);
        } catch (SQLException failed) {
            if ("42501".equals(failed.getSQLState())) {
                // A table or column made since the last pass: set up what needs it, then try once more. Setup has its
                // own connections, so it never waits on the ones saves hold.
                // A save never runs the pass on its own thread: it starts one in the background and waits for it at
                // most two seconds. Only the tables this report reads decide whether it is still being set up.
                boolean inSave = TransactionSynchronizationManager.isActualTransactionActive();
                if (inSave) {
                    if (readsPending(sql)) {
                        secureSoon(true);
                        awaitPass(2);
                    }
                } else {
                    securePass(5);
                }
                if (readsPending(sql)) {
                    throw new BaobabConflictException("SQL reports are still being set up for a table this report reads. Try again in a minute.", failed);
                }
                try {
                    attempt(tenant, role, sql, parameters, timeoutSeconds, fetchSize, work);
                    return;
                } catch (SQLException again) {
                    throw "42501".equals(again.getSQLState()) && readsPending(sql)
                            ? new BaobabConflictException("SQL reports are still being set up for a table this report reads. Try again in a minute.", again)
                            : refused(again);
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
            lastUsed.put(tenant, System.nanoTime());
            HikariDataSource pool = poolFor(tenant, role);
            makeRoom(pool);
            Connection connection;
            try {
                connection = pool.getConnection();
            } catch (SQLException busy) {
                if (!authenticationFailed(busy)) {
                    throw new BaobabConflictException("Too many reports are running in this workspace. Try again in a moment.", busy);
                }
                // Another server, or a new site key, set the password last: set it from this server's key, and start
                // a new pool, since the old one keeps the password it was made with.
                if (pools.remove(tenant, pool)) pool.close();
                resetPassword(role);
                connection = poolFor(tenant, role).getConnection();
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

    /**
     * Keeps the connections open on this server for SQL reports at the cap: when they reach it, the idle connections
     * of other workspaces' pools are closed now instead of after their idle time.
     */
    private void makeRoom(HikariDataSource mine) {
        int open = 0;
        for (HikariDataSource pool : pools.values()) {
            var bean = pool.getHikariPoolMXBean();
            if (bean != null) open += bean.getTotalConnections();
        }
        if (open < maxConnections) return;
        pools.values().stream().filter(pool -> pool != mine)
                .filter(pool -> pool.getHikariPoolMXBean() != null && pool.getHikariPoolMXBean().getIdleConnections() > 0)
                .sorted(Comparator.comparingLong(pool -> lastUsed.getOrDefault(tenantOf(pool), 0L)))
                .forEach(pool -> pool.getHikariPoolMXBean().softEvictConnections());
    }

    private String tenantOf(HikariDataSource pool) {
        return pools.entrySet().stream().filter(entry -> entry.getValue() == pool).map(Map.Entry::getKey).findFirst().orElse("");
    }

    private static boolean authenticationFailed(SQLException failed) {
        for (Throwable cause = failed; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "28P01".equals(sql.getSQLState())) return true;
            if (String.valueOf(cause.getMessage()).contains("password authentication failed")) return true;
        }
        return false;
    }

    /**
     * The workspace's pool. Pools keep no idle connection for long, and when there are as many pools as the server's
     * cap allows, the least recently used idle one is closed first, so idle pools can't hold connections the cap
     * would refuse.
     */
    private HikariDataSource poolFor(String tenant, String role) {
        HikariDataSource existing = pools.get(tenant);
        if (existing != null) return existing;
        synchronized (pools) {
            while (pools.size() >= maxConnections) {
                String idlest = pools.entrySet().stream()
                        .filter(entry -> entry.getValue().getHikariPoolMXBean() == null || entry.getValue().getHikariPoolMXBean().getActiveConnections() == 0)
                        .min(Comparator.comparingLong(entry -> lastUsed.getOrDefault(entry.getKey(), 0L)))
                        .map(Map.Entry::getKey).orElse(null);
                if (idlest == null) break;
                HikariDataSource closed = pools.remove(idlest);
                if (closed != null) closed.close();
            }
            return pools.computeIfAbsent(tenant, key -> pool(role));
        }
    }

    /** The workspace's login, made with its row in its own committed transaction the first time it is needed. */
    private String login(String tenant) {
        String known = ready.get(tenant);
        if (known != null) return known;
        String role = role(tenant);
        setup(Lock.WAIT, connection -> {
            try (Statement sql = connection.createStatement()) {
                boolean allowed = bool(connection, "SELECT rolsuper OR rolcreaterole FROM pg_roles WHERE rolname = current_user");
                boolean exists = bool(connection, "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = " + literal(role) + ")");
                boolean group = bool(connection, "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = " + literal(GROUP) + ")");
                if ((!exists || !group) && !allowed) {
                    throw new BaobabValidationException("SQL reports need their own database login for each workspace, and Baobab's "
                            + "database login may not create logins. Grant it CREATEROLE (ALTER ROLE <login> CREATEROLE) or turn SQL reports off.");
                }
                shared(connection);
                if (!exists) {
                    // A SCRAM verifier, never the password itself, so statement logs and monitoring don't hold it.
                    sql.execute("CREATE ROLE " + role + " LOGIN PASSWORD " + literal(verifier(role))
                            + " NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS CONNECTION LIMIT " + loginConnectionLimit
                            + " IN ROLE " + GROUP);
                    sql.execute("ALTER ROLE " + role + " SET statement_timeout = '30s'");
                    sql.execute("ALTER ROLE " + role + " SET default_transaction_read_only = on");
                    sql.execute("ALTER ROLE " + role + " SET idle_in_transaction_session_timeout = '60s'");
                    log.info("Made a database login for SQL reports in workspace {}", tenant);
                } else if (allowed && !bool(connection, "SELECT rolconnlimit = " + loginConnectionLimit + " FROM pg_roles WHERE rolname = " + literal(role))) {
                    sql.execute("ALTER ROLE " + role + " CONNECTION LIMIT " + loginConnectionLimit);
                }
                try (PreparedStatement row = connection.prepareStatement("INSERT INTO " + LOGINS + " (role_name, tenant_id) VALUES (?, ?) "
                        + "ON CONFLICT (role_name) DO UPDATE SET tenant_id = EXCLUDED.tenant_id")) {
                    row.setString(1, role);
                    row.setString(2, tenant);
                    row.executeUpdate();
                }
            }
        });
        ready.put(tenant, role);
        return role;
    }

    /** The group, the login table and its policy, made once in their own transaction. */
    private void ensureShared() {
        if (sharedReady) return;
        setup(Lock.WAIT, this::shared);
    }

    /**
     * The group, the login table with its own row policy, the database and schema grants, and the write-ahead-log
     * function taken from everyone where this login may. Asks the catalog first, so a second call changes nothing.
     */
    private void shared(Connection connection) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            if (!bool(connection, "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = " + literal(GROUP) + ")")) {
                sql.execute("CREATE ROLE " + GROUP + " NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS");
            }
            sql.execute("CREATE TABLE IF NOT EXISTS " + LOGINS + " (role_name name PRIMARY KEY, tenant_id varchar(255) NOT NULL)");
            if (!bool(connection, "SELECT relrowsecurity FROM pg_class WHERE oid = " + literal(LOGINS) + "::regclass")) {
                sql.execute("ALTER TABLE " + LOGINS + " ENABLE ROW LEVEL SECURITY");
            }
            if (!bool(connection, "SELECT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = current_schema() AND tablename = "
                    + literal(LOGINS) + " AND policyname = " + literal(POLICY) + ")")) {
                sql.execute("CREATE POLICY " + POLICY + " ON " + LOGINS + " FOR SELECT TO " + GROUP + " USING (role_name = current_user)");
            }
            if (!bool(connection, "SELECT has_table_privilege(" + literal(GROUP) + ", " + literal(LOGINS) + ", 'SELECT')")) {
                sql.execute("GRANT SELECT ON " + LOGINS + " TO " + GROUP);
            }
            if (!bool(connection, "SELECT has_database_privilege(" + literal(GROUP) + ", current_database(), 'CONNECT')")) {
                sql.execute("GRANT CONNECT ON DATABASE " + identifier(string(connection, "SELECT current_database()")) + " TO " + GROUP);
            }
            if (!bool(connection, "SELECT has_schema_privilege(" + literal(GROUP) + ", current_schema(), 'USAGE')")) {
                sql.execute("GRANT USAGE ON SCHEMA " + identifier(string(connection, "SELECT current_schema()")) + " TO " + GROUP);
            }
            boolean superuser = bool(connection, "SELECT rolsuper FROM pg_roles WHERE rolname = current_user");
            List<String> open = new ArrayList<>();
            for (String function : WAL_WRITERS) {
                // Only the forms this PostgreSQL version has: 17 and later take four arguments, 16 and earlier three.
                if (string(connection, "SELECT to_regprocedure(" + literal(function) + ")") == null) continue;
                if (!bool(connection, "SELECT has_function_privilege(" + literal(GROUP) + ", " + literal(function) + ", 'EXECUTE')")) continue;
                if (superuser) sql.execute("REVOKE EXECUTE ON FUNCTION " + function + " FROM PUBLIC");
                else open.add(function);
            }
            if (!open.isEmpty() && !walWarned) {
                walWarned = true;
                log.warn("SQL reports can write without limit to the database's write-ahead log. As a database superuser, run: "
                        + "REVOKE EXECUTE ON FUNCTION {} FROM PUBLIC;", String.join(", ", open));
            }
        }
        sharedReady = true;
    }

    /** Spring's shared engine; a standalone one is made only when none was injected (plain unit tests). */
    private volatile BaobabAsync asyncEngine;

    @Autowired(required = false)
    void setAsync(BaobabAsync async) {
        this.asyncEngine = async;
    }

    /** Setup passes run one at a time ({@code reports.setup} has a limit of 1), at most ten minutes each. */
    private AsyncRun async() {
        if (asyncEngine == null) synchronized (this) { if (asyncEngine == null) asyncEngine = new BaobabAsync(); }
        return asyncEngine.run().name("reports.setup").within(Duration.ofMinutes(10));
    }

    /** Starts a background pass when one is due, so no request waits for the tables to be checked. */
    private void secureSoon() {
        secureSoon(false);
    }

    /** As {@link #secureSoon()}; {@code now} starts a pass even when the last one was recent. */
    private void secureSoon(boolean now) {
        Instant last = tablesChecked;
        if (!now && last != null && last.plus(RECHECK).isAfter(Instant.now())) return;
        if (!securing.compareAndSet(false, true)) return;
        try {
            async().background(() -> {
                try {
                    secureTables();
                } catch (RuntimeException failed) {
                    log.info("SQL report access check left for later: {}", failed.getMessage());
                } finally {
                    securing.set(false);
                }
            });
        } catch (BaobabAsyncException busy) {
            securing.set(false);
        }
    }

    /**
     * A pass now, for a report refused a table or column. One at a time on this server: when one is already running,
     * waits up to {@code seconds} for it to end, then runs its own (quick when that pass set everything up). False
     * when it could not run in that time.
     */
    private boolean securePass(int seconds) {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!securing.compareAndSet(false, true)) {
            if (System.nanoTime() > until) return false;
            try {
                Thread.sleep(100);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        try {
            ensureShared();
            secureTables();
            return true;
        } finally {
            securing.set(false);
        }
    }

    private volatile boolean tablesPending;

    private static final Pattern TABLE_NAME = Pattern.compile("(?i)\"?(tab[a-z0-9_]+)\"?");

    /** Whether a table this SQL names is left for later or still needs setting up. */
    private boolean readsPending(String sql) {
        Set<String> named = new HashSet<>();
        Matcher matcher = TABLE_NAME.matcher(COMMENT.matcher(sql).replaceAll(" "));
        while (matcher.find()) named.add(matcher.group(1).toLowerCase(Locale.ROOT));
        if (named.isEmpty()) return false;
        for (String table : leftUntil.keySet()) {
            if (named.contains(table.toLowerCase(Locale.ROOT))) return true;
        }
        // The catalog is asked about these tables only, so the cost follows the report, not how many tables exist.
        return !tablesNeedingWork(hiddenColumns(), named).isEmpty();
    }

    /** SQL comments, so a table named only in one doesn't count as read. */
    private static final Pattern COMMENT = Pattern.compile("(?s)--[^\\n]*|/\\*.*?\\*/");

    /** Waits up to {@code seconds} for a running pass to end. */
    private void awaitPass(int seconds) {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (securing.get() && System.nanoTime() < until) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * Puts the document tables that need it under the shared policy and grants their readable columns. One catalog
     * query finds them; each is then set up in its own transaction (row security, then the policy, then the grant, so
     * a table is never granted without its policy), unless another server is setting tables up at that moment or its
     * lock is not free within half a second: then it is tried again shortly, and a pass stops after three such tables.
     */
    private void secureTables() {
        Map<String, Set<String>> hidden = hiddenColumns();
        List<String> needed = tablesNeedingWork(hidden);
        boolean left = false;
        int busyTables = 0;
        Instant now = Instant.now();
        for (String table : needed) {
            if (busyTables >= BUSY_TABLES_PER_PASS) {
                // Something is holding many tables (a backup or a long export): leave the rest for the next pass.
                left = true;
                break;
            }
            if (leftUntil.getOrDefault(table, Instant.MIN).isAfter(now)) {
                left = true;
                continue;
            }
            try {
                if (!setup(Lock.TRY, connection -> secureTable(connection, table, hidden.getOrDefault(table.toLowerCase(Locale.ROOT), Set.of())))) {
                    left = true;
                } else {
                    leftUntil.remove(table);
                }
            } catch (RuntimeException busy) {
                left = true;
                // Its lock was held by a reader: wait 30 s before queueing behind it again, then a minute each time.
                long wait = leftUntil.containsKey(table) ? 2 * RETRY.toSeconds() : RETRY.toSeconds();
                leftUntil.put(table, Instant.now().plusSeconds(wait));
                busyTables++;
                log.info("SQL report access for {} is left for {} s: {}", table, wait, busy.getMessage());
            }
        }
        tablesPending = left;
        if (!left) dropOldLogins();
        // Checked again after the usual wait, or soon when a table was left.
        tablesChecked = left ? Instant.now().minus(RECHECK).plus(RETRY) : Instant.now();
    }

    /** The document tables not yet under the shared policy with the right column grants, from one catalog query. */
    private List<String> tablesNeedingWork(Map<String, Set<String>> hidden) {
        return tablesNeedingWork(hidden, null);
    }

    /** As above, looking only at {@code only} (lower-case names) when given: what a refused report reads. */
    private List<String> tablesNeedingWork(Map<String, Set<String>> hidden, Set<String> only) {
        List<String> needed = new ArrayList<>();
        setup(Lock.NONE, connection -> {
            try (PreparedStatement query = connection.prepareStatement("""
                    SELECT c.relname, c.relrowsecurity, has_table_privilege(?, c.oid, 'SELECT'),
                           EXISTS (SELECT 1 FROM pg_policies p WHERE p.schemaname = n.nspname AND p.tablename = c.relname AND p.policyname = ?),
                           EXISTS (SELECT 1 FROM pg_policies p WHERE p.schemaname = n.nspname AND p.tablename = c.relname
                                   AND p.policyname LIKE 'baobab\\_report\\_%'),
                           ARRAY(SELECT a.attname::text FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped ORDER BY a.attnum),
                           ARRAY(SELECT has_column_privilege(?, c.oid, a.attnum, 'SELECT') FROM pg_attribute a
                                 WHERE a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped ORDER BY a.attnum)
                    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE n.nspname = current_schema() AND c.relkind IN ('r', 'p') AND c.relname LIKE 'tab%'
                      AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped)
                    """ + (only == null ? "" : " AND lower(c.relname) = ANY (?)"))) {
                query.setString(1, GROUP);
                query.setString(2, POLICY);
                query.setString(3, GROUP);
                if (only != null) query.setArray(4, connection.createArrayOf("text", only.toArray()));
                try (ResultSet rs = query.executeQuery()) {
                    while (rs.next()) {
                        String table = rs.getString(1);
                        boolean ok = rs.getBoolean(2) && !rs.getBoolean(3) && rs.getBoolean(4) && !rs.getBoolean(5);
                        String[] columns = (String[]) rs.getArray(6).getArray();
                        Boolean[] granted = (Boolean[]) rs.getArray(7).getArray();
                        Set<String> secret = hidden.getOrDefault(table.toLowerCase(Locale.ROOT), Set.of());
                        for (int i = 0; ok && i < columns.length; i++) {
                            String lower = columns[i].toLowerCase(Locale.ROOT);
                            boolean hide = secret.contains(lower) || SECRET_NAME.matcher(lower).find();
                            if (hide == Boolean.TRUE.equals(granted[i])) ok = false;
                        }
                        if (!ok) needed.add(table);
                    }
                }
            }
        });
        return needed;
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
        Map<String, Set<String>> hidden = new HashMap<>();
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

    /** How setup takes the advisory lock every server shares: not at all (reading), waiting for it, or only if free. */
    private enum Lock { NONE, WAIT, TRY }

    /**
     * Runs setup on its own connection and transaction, never the caller's, waiting at most half a second for a table
     * lock. Committed when it returns true; false when the lock was asked for only if free and another server held it.
     */
    private boolean setup(Lock lock, Setup work) {
        try (Connection connection = setupPool().getConnection()) {
            boolean auto = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                try (Statement sql = connection.createStatement()) {
                    if (lock == Lock.WAIT) sql.execute("SET LOCAL lock_timeout = '10s'");
                    if (lock == Lock.WAIT) sql.execute("SELECT pg_advisory_xact_lock(" + SETUP_LOCK + ")");
                    if (lock == Lock.TRY && !bool(connection, "SELECT pg_try_advisory_xact_lock(" + SETUP_LOCK + ")")) {
                        connection.rollback();
                        return false;
                    }
                    // Table locks: wait briefly, so a long read elsewhere never queues everyone behind this.
                    sql.execute("SET LOCAL lock_timeout = '500ms'");
                }
                work.run(connection);
                connection.commit();
                return true;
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
        setup(Lock.WAIT, connection -> {
            try (Statement sql = connection.createStatement()) {
                sql.execute("ALTER ROLE " + role + " PASSWORD " + literal(verifier(role)));
            }
        });
    }

    /**
     * Two connections with Baobab's own login, kept apart from the main pool: a save holding a main connection while
     * a workspace's login is made can then never wait on the connections other saves hold.
     */
    private HikariDataSource setupPool() {
        HikariDataSource existing = setupPool;
        if (existing != null) return existing;
        synchronized (this) {
            if (setupPool != null) return setupPool;
            HikariDataSource source = mainPool.getIfAvailable();
            if (source == null) throw new BaobabConfigurationException("SQL reports need Baobab's database connection settings.");
            HikariDataSource pool = new HikariDataSource();
            pool.setPoolName("BaobabReportSetup");
            pool.setJdbcUrl(source.getJdbcUrl());
            if (source.getDriverClassName() != null) pool.setDriverClassName(source.getDriverClassName());
            pool.setUsername(source.getUsername());
            pool.setPassword(source.getPassword());
            pool.setMaximumPoolSize(2);
            pool.setMinimumIdle(0);
            pool.setIdleTimeout(10_000);
            pool.setConnectionTimeout(5_000);
            pool.addDataSourceProperty("ApplicationName", "baobab-report-setup");
            setupPool = pool;
            return pool;
        }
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
        pool.setIdleTimeout(10_000);
        pool.setMaxLifetime(600_000);
        // So the database's own views of sessions and slow statements say which they are.
        pool.addDataSourceProperty("ApplicationName", "baobab-report");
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
        return PasswordUtil.encodeScramSha256(password(role).toCharArray());
    }

    private JdbcTemplate jdbc() {
        JdbcTemplate jdbc = main.getIfAvailable();
        if (jdbc == null) throw new BaobabConfigurationException("SQL reports need Baobab's database.");
        return jdbc;
    }

    private static byte[] sha256(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (NoSuchAlgorithmException impossible) {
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
        HikariDataSource setup = setupPool;
        if (setup != null) setup.close();
    }
}
