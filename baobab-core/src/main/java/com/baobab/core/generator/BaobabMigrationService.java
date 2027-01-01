package com.baobab.core.generator;

import java.io.IOException;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.LoggerFactory;

import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.persistence.BaobabSqlDialect;
import lombok.extern.slf4j.Slf4j;
import liquibase.Liquibase;
import liquibase.Scope;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.changelog.FastCheckService;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.resource.DirectoryResourceAccessor;
import liquibase.resource.ResourceAccessor;
import liquibase.ui.LoggerUIService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

@Service
@Slf4j
public class BaobabMigrationService {

    /** Changelogs applied successfully, by key and content hash, shared by every server on the database. */
    static final String LEDGER = "baobab_applied_changelog";
    private static final Pattern ALWAYS_RERUN = Pattern.compile("runAlways\\s*=\\s*\"true\"|<include", Pattern.CASE_INSENSITIVE);

    /**
     * Liquibase keeps its lock services in shared static state and clears all of them after every run, so a run
     * that overlaps another can leave its database locked. One runs at a time in this process; Liquibase's own
     * database lock still keeps separate servers apart.
     */
    private static final ReentrantLock LIQUIBASE = new ReentrantLock();

    private final DataSource dataSource;
    private final boolean skipUnchanged;
    private volatile boolean ledgerReady;

    public BaobabMigrationService(DataSource dataSource) {
        this(dataSource, true);
    }

    @Autowired
    public BaobabMigrationService(DataSource dataSource,
                                  @Value("${baobab.schema.skip-unchanged:true}") boolean skipUnchanged) {
        this.dataSource = dataSource;
        this.skipUnchanged = skipUnchanged;
    }

    /**
     * Applies a changelog unless the same content was applied successfully before under {@code key}.
     * Starting Liquibase takes its lock and reads its history, about 80 ms a file, which every boot
     * paid for every document and app changelog even when nothing had changed. Files with
     * {@code runAlways} change sets or {@code <include>}s always run, because their content
     * alone does not say whether running them again would change anything.
     *
     * @return whether Liquibase ran
     */
    public boolean executeMigrationIfChanged(String key, String changelogPath) {
        String hash;
        String content;
        try {
            byte[] bytes = Files.readAllBytes(Path.of(changelogPath));
            content = new String(bytes, StandardCharsets.UTF_8);
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Cannot read changelog " + changelogPath, exception);
        }
        boolean skippable = skipUnchanged && !ALWAYS_RERUN.matcher(content).find();
        if (skippable && hash.equals(appliedHash(key))) {
            return false;
        }
        executeMigration(changelogPath);
        if (skippable) {
            recordApplied(key, hash);
        }
        return true;
    }

    public void executeMigration(String changelogPath) {
        File changelogFile = new File(changelogPath);
        try {
            // Resolve the changelog relative to its own directory.
            runLiquibase(changelogFile.getName(), new DirectoryResourceAccessor(changelogFile.getParentFile()));
        } catch (Exception e) {
            log.error("Migration failed for {}: {}", changelogFile.getName(), e.getMessage());
            throw new BaobabPersistenceException("Live migration failed for " + changelogPath, e);
        }
    }

    /**
     * Applies a changelog shipped on the classpath, such as a framework module's own tables, unless the same
     * content was applied successfully before under {@code key}. Liquibase still records every changeset.
     *
     * @return whether Liquibase ran
     */
    public boolean executeClasspathMigrationIfChanged(String key, String resource, ClassLoader loader) {
        byte[] bytes;
        try (var stream = loader.getResourceAsStream(resource)) {
            if (stream == null) throw new BaobabPersistenceException("Missing changelog " + resource);
            bytes = stream.readAllBytes();
        } catch (IOException exception) {
            throw new BaobabPersistenceException("Cannot read changelog " + resource, exception);
        }
        String hash = sha256(new String(bytes, StandardCharsets.UTF_8));
        boolean skippable = skipUnchanged && !ALWAYS_RERUN.matcher(new String(bytes, StandardCharsets.UTF_8)).find();
        if (skippable && hash.equals(appliedHash(key))) {
            return false;
        }
        try {
            runLiquibase(resource, new ClassLoaderResourceAccessor(loader));
        } catch (Exception e) {
            log.error("Migration failed for {}: {}", resource, e.getMessage());
            throw new BaobabPersistenceException("Live migration failed for " + resource, e);
        }
        if (skippable) {
            recordApplied(key, hash);
        }
        return true;
    }

    private volatile boolean staleLockChecked;
    @Value("${baobab.schema.stale-lock-minutes:30}")
    private long staleLockMinutes = 30;

    /** Drops one of Baobab's own indexes by name; on PostgreSQL without blocking writes. */
    public void dropIndex(String indexName) {
        String quoted = "\"" + indexName.replace("\"", "") + "\"";
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            statement.execute(isPostgres() ? "DROP INDEX CONCURRENTLY IF EXISTS " + quoted : "DROP INDEX IF EXISTS " + quoted);
            log.info("Dropped the search index {}, no longer used", indexName);
        } catch (Exception exception) {
            log.warn("Could not drop the index {}: {}", indexName, exception.getMessage());
        }
    }

    private void runLiquibase(String changelog, ResourceAccessor resources) throws Exception {
        if (!staleLockChecked) {
            // Before the first change set of this start, framework, app or document: a lock left by a killed start
            // would otherwise block all of them.
            staleLockChecked = true;
            releaseStaleLock(staleLockMinutes);
        }
        LIQUIBASE.lock();
        boolean postgres = isPostgres();
        try (Connection connection = dataSource.getConnection()) {
            // Liquibase stamps its lock with the database clock in the session's zone. In UTC, every server's stamp
            // reads the same, so a stale lock is judged by its real age whatever zone each server runs in.
            if (postgres) {
                try (Statement zone = connection.createStatement()) { zone.execute("SET TIME ZONE 'UTC'"); }
                holdMigrationLock(connection);
            }
            try {
                runOn(connection, changelog, resources);
            } finally {
                if (postgres) {
                    try (Statement zone = connection.createStatement()) {
                        zone.execute("SELECT pg_advisory_unlock(hashtext('" + MIGRATION_LOCK + "'))");
                        zone.execute("RESET TIME ZONE");
                    }
                }
            }
        } finally {
            LIQUIBASE.unlock();
        }
    }

    private static void runOn(Connection connection, String changelog, ResourceAccessor resources) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(connection));
        Liquibase liquibase = new Liquibase(changelog, resources, database);
        LoggerUIService uiService = new LoggerUIService();
        uiService.setStandardLogLevel(Level.FINE);
        uiService.setErrorLogLevel(Level.WARNING);
        // Liquibase remembers by file name that a changelog had nothing left to do; generated files keep
        // their name when their content changes.
        Scope.getCurrentScope().getSingleton(FastCheckService.class).clearCache();
        Scope.child(
                Map.of(Scope.Attr.ui.name(), uiService),
                () -> liquibase.update(new Contexts(), new LabelExpression()));
    }

    /**
     * Whether {@code inputs} (a fingerprint of what a changelog would be generated from) were already
     * brought to the database under {@code key}, so generating the changelog again can be skipped.
     */
    public boolean alreadyApplied(String key, String inputs) {
        return skipUnchanged && sha256(inputs).equals(appliedHash(key));
    }

    /** Records that the changelog generated from {@code inputs} was applied under {@code key}. */
    public void markApplied(String key, String inputs) {
        if (skipUnchanged) {
            recordApplied(key, sha256(inputs));
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String appliedHash(String key) {
        ensureLedger();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT content_sha256 FROM " + LEDGER + " WHERE changelog_key = ?")) {
            statement.setString(1, key);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getString(1) : null;
            }
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Cannot read applied changelog " + key, exception);
        }
    }

    private void recordApplied(String key, String hash) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(true);
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE " + LEDGER + " SET content_sha256 = ?, applied_at = ? WHERE changelog_key = ?")) {
                update.setString(1, hash);
                update.setLong(2, System.currentTimeMillis());
                update.setString(3, key);
                if (update.executeUpdate() > 0) {
                    return;
                }
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO " + LEDGER + " (changelog_key, content_sha256, applied_at) VALUES (?, ?, ?)")) {
                insert.setString(1, key);
                insert.setString(2, hash);
                insert.setLong(3, System.currentTimeMillis());
                insert.executeUpdate();
            }
        } catch (SQLIntegrityConstraintViolationException anotherServerRecordedIt) {
            // Two servers applied the same file at once; either record is right.
        } catch (Exception exception) {
            // Not recording only means the file runs again next time, which Liquibase makes harmless.
            log.warn("Could not record applied changelog {}: {}", key, exception.getMessage());
        }
    }

    private void ensureLedger() {
        if (ledgerReady) {
            return;
        }
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS " + LEDGER + " (changelog_key VARCHAR(400) PRIMARY KEY, "
                    + "content_sha256 VARCHAR(64) NOT NULL, applied_at BIGINT NOT NULL)");
            ledgerReady = true;
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Cannot prepare the applied changelog table", exception);
        }
    }

    /** The tables in the database that are named like a document's, as the database writes them. */
    Set<String> getDocumentTables() {
        try (Connection connection = dataSource.getConnection()) {
            Set<String> tables = new HashSet<>();
            try (ResultSet resultSet = connection.getMetaData().getTables(null, connection.getSchema(), null, new String[]{"TABLE", "BASE TABLE"})) {
                while (resultSet.next()) {
                    String name = resultSet.getString("TABLE_NAME");
                    if (name.toLowerCase(Locale.ROOT).startsWith("tab")) {
                        tables.add(name);
                    }
                }
            }
            return tables;
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to list tables", exception);
        }
    }

    public List<String> getExistingColumns(String tableName) {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            List<String> columns = new ArrayList<>();
            try (ResultSet resultSet = metaData.getColumns(null, null, tableName, null)) {
                while (resultSet.next()) {
                    columns.add(resultSet.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                }
            }
            if (!columns.isEmpty()) {
                return List.copyOf(columns);
            }
            try (ResultSet resultSet = metaData.getColumns(null, null, tableName.toUpperCase(Locale.ROOT), null)) {
                while (resultSet.next()) {
                    columns.add(resultSet.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                }
            }
            return List.copyOf(columns);
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to inspect columns for " + tableName, exception);
        }
    }

    /**
     * Each column's type family (text, int, decimal, date, timestamp, boolean, uuid or other), by lower-case
     * column name, so a field whose type changed can be told apart from one that only moved.
     */
    public Map<String, String> getExistingColumnTypes(String tableName) {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            Map<String, String> types = new LinkedHashMap<>();
            for (String candidate : List.of(tableName, tableName.toUpperCase(Locale.ROOT))) {
                try (ResultSet resultSet = metaData.getColumns(null, null, candidate, null)) {
                    while (resultSet.next()) {
                        types.put(resultSet.getString("COLUMN_NAME").toLowerCase(Locale.ROOT),
                                typeFamily(resultSet.getString("TYPE_NAME")));
                    }
                }
                if (!types.isEmpty()) {
                    break;
                }
            }
            return Map.copyOf(types);
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to inspect column types for " + tableName, exception);
        }
    }

    /** The decimal places of each numeric column of a table, keyed by lower-case column name. */
    public Map<String, Integer> getExistingDecimalScales(String tableName) {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            Map<String, Integer> scales = new LinkedHashMap<>();
            for (String candidate : List.of(tableName, tableName.toUpperCase(Locale.ROOT))) {
                try (ResultSet resultSet = metaData.getColumns(null, null, candidate, null)) {
                    while (resultSet.next()) {
                        String type = resultSet.getString("TYPE_NAME").toLowerCase(Locale.ROOT);
                        if (type.startsWith("numeric") || type.startsWith("decimal")) {
                            scales.put(resultSet.getString("COLUMN_NAME").toLowerCase(Locale.ROOT), resultSet.getInt("DECIMAL_DIGITS"));
                        }
                    }
                }
                if (!scales.isEmpty()) break;
            }
            return Map.copyOf(scales);
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to inspect column types for " + tableName, exception);
        }
    }

    /** The family of an SQL type, as PostgreSQL or H2 names it, or as Baobab writes it in a changelog. */
    public static String typeFamily(String typeName) {
        String type = typeName == null ? "" : typeName.trim().toLowerCase(Locale.ROOT);
        if (type.contains("uuid")) return "uuid";
        if (type.startsWith("bool")) return "boolean";
        if (type.contains("timestamp")) return "timestamp";
        if (type.equals("date")) return "date";
        if (type.startsWith("int") || type.equals("smallint") || type.equals("bigint") || type.startsWith("serial")) return "int";
        if (type.startsWith("numeric") || type.startsWith("decimal") || type.startsWith("decfloat")
                || type.startsWith("double") || type.startsWith("real") || type.startsWith("float")) return "decimal";
        if (type.contains("char") || type.contains("text") || type.contains("clob")) return "text";
        return "other";
    }

    public Set<String> getExistingForeignKeys(String tableName) {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            Set<String> foreignKeys = new HashSet<>();
            try (ResultSet resultSet = metaData.getImportedKeys(null, null, tableName)) {
                while (resultSet.next()) {
                    foreignKeys.add(resultSet.getString("FK_NAME").toLowerCase(Locale.ROOT));
                }
            }
            if (!foreignKeys.isEmpty()) {
                return Set.copyOf(foreignKeys);
            }
            try (ResultSet resultSet = metaData.getImportedKeys(null, null, tableName.toUpperCase(Locale.ROOT))) {
                while (resultSet.next()) {
                    foreignKeys.add(resultSet.getString("FK_NAME").toLowerCase(Locale.ROOT));
                }
            }
            return Set.copyOf(foreignKeys);
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to inspect foreign keys for " + tableName, exception);
        }
    }

    /** The table's index names, lower-case; empty when the table does not exist yet. */
    public Set<String> getExistingIndexes(String tableName) {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            Set<String> indexes = new HashSet<>();
            for (String candidate : List.of(tableName, tableName.toUpperCase(Locale.ROOT))) {
                try (ResultSet resultSet = metaData.getIndexInfo(null, null, candidate, false, true)) {
                    while (resultSet.next()) {
                        String name = resultSet.getString("INDEX_NAME");
                        if (name != null) {
                            indexes.add(name.toLowerCase(Locale.ROOT));
                        }
                    }
                }
                if (!indexes.isEmpty()) {
                    break;
                }
            }
            return Set.copyOf(indexes);
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to inspect indexes for " + tableName, exception);
        }
    }

    /**
     * Builds a PostgreSQL index Baobab needs outside document definitions, without blocking writes, and builds it again
     * when an earlier build was stopped part way (an invalid index is maintained on every write but never read). One
     * server builds at a time: two concurrent builds of one index deadlock. Returns whether the index is there and valid,
     * so the caller tries again later when not; always true on other databases.
     */
    public boolean ensureIndex(String indexName, String createSql) {
        return ensureIndex(indexName, createSql, null);
    }

    /**
     * As {@link #ensureIndex(String, String)}, running {@code prepareSql} first only when the index must be built, such
     * as removing duplicate rows a unique index would refuse. A built index never runs it again.
     */
    public boolean ensureIndex(String indexName, String createSql, String prepareSql) {
        if (!isPostgres()) return true;
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(true);
            try (var statement = connection.prepareStatement("SELECT pg_try_advisory_lock(hashtext(?))")) {
                statement.setString(1, "baobab-index:" + indexName);
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next() || !rows.getBoolean(1)) return false; // another server is building it
                }
            }
            try {
                Boolean valid = indexValid(connection, indexName);
                if (Boolean.TRUE.equals(valid)) return true;
                try (var statement = connection.createStatement()) {
                    if (valid != null) {
                        statement.execute("DROP INDEX CONCURRENTLY IF EXISTS " + indexName);
                        log.warn("Dropped the unfinished index {}; it is built again now", indexName);
                    }
                    if (prepareSql != null) {
                        int removed = statement.executeUpdate(prepareSql);
                        if (removed > 0) log.warn("Removed {} rows before building {}", removed, indexName);
                    }
                    statement.execute(createSql);
                }
                return Boolean.TRUE.equals(indexValid(connection, indexName));
            } finally {
                try (var statement = connection.prepareStatement("SELECT pg_advisory_unlock(hashtext(?))")) {
                    statement.setString(1, "baobab-index:" + indexName);
                    statement.execute();
                }
            }
        } catch (Exception exception) {
            log.warn("Could not build the index {}: {}", indexName, exception.getMessage());
            return false;
        }
    }

    /** Whether the index is valid, or null when there is none. */
    private static Boolean indexValid(Connection connection, String indexName) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT i.indisvalid FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid WHERE c.relname = ?")) {
            statement.setString(1, indexName);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getBoolean(1) : null;
            }
        }
    }

    /**
     * Whether two records already share a non-empty value in {@code column}, within one tenant when
     * {@code tenantScoped}. A unique index cannot be created over such rows.
     */
    public boolean hasDuplicateValues(String tableName, String column, boolean tenantScoped, boolean textColumn) {
        String groupBy = tenantScoped ? "tenant_id, " + column : column;
        String blank = textColumn ? " AND " + column + " <> ''" : "";
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            String table = BaobabSqlDialect.fromShortName(connection.getMetaData().getDatabaseProductName()).tableName(tableName);
            statement.setMaxRows(1);
            try (ResultSet resultSet = statement.executeQuery("SELECT 1 FROM " + table + " WHERE " + column + " IS NOT NULL"
                    + blank + " GROUP BY " + groupBy + " HAVING COUNT(*) > 1")) {
                return resultSet.next();
            }
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to check " + tableName + "." + column + " for duplicate values", exception);
        }
    }

    private volatile Boolean postgres;

    /** Whether the database is PostgreSQL; asked once. */
    public boolean isPostgres() {
        Boolean known = postgres;
        if (known == null) {
            known = "postgresql".equalsIgnoreCase(databaseShortName());
            postgres = known;
        }
        return known;
    }

    private volatile Boolean trigram;

    /**
     * Whether PostgreSQL's {@code pg_trgm} extension is there for "contains" search indexes. Baobab adds it once when
     * the database account may (it is a trusted extension from PostgreSQL 13); otherwise searches work without it.
     */
    public boolean trigramAvailable() {
        Boolean known = trigram;
        if (known != null) return known;
        known = false;
        if (isPostgres()) {
            try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                connection.setAutoCommit(true);
                try {
                    statement.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm");
                } catch (SQLException refused) {
                    log.info(
                            "pg_trgm cannot be added by this database account; text searches run without their indexes");
                }
                // Usable only when its operator class is visible on the search path, wherever the extension lives.
                try (ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM pg_opclass WHERE opcname = 'gin_trgm_ops' AND pg_opclass_is_visible(oid)")) {
                    known = rows.next() && rows.getInt(1) > 0;
                }
            } catch (Exception exception) {
                known = false;
            }
        }
        trigram = known;
        return known;
    }

    private final Set<String> resync = ConcurrentHashMap.newKeySet();

    /** Whether a table lost an unfinished index at this start, so its schema is synced again whatever the ledger says. */
    public boolean needsResync(String tableName) {
        return tableName != null && resync.contains(tableName.toLowerCase(Locale.ROOT));
    }

    /**
     * Drops Baobab's indexes (bidx_, fidx_, fuq_) that a cancelled {@code CREATE INDEX CONCURRENTLY} left invalid, in
     * one query for the whole database: PostgreSQL keeps maintaining them on every write but never reads them. A build
     * another server is running right now is left alone. Their tables are synced again at this start.
     */
    public void dropInvalidIndexes() {
        if (!isPostgres()) return;
        try (Connection connection = dataSource.getConnection()) {
            List<String[]> invalid = new ArrayList<>();
            // A build in progress holds a share-update-exclusive lock on its table; pg_locks shows it to every role.
            try (var statement = connection.createStatement(); ResultSet rows = statement.executeQuery(
                    "SELECT c.relname, t.relname FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid JOIN pg_class t ON t.oid = i.indrelid"
                            + " WHERE NOT i.indisvalid AND (c.relname LIKE 'bidx\\_%' OR c.relname LIKE 'fidx\\_%' OR c.relname LIKE 'fuq\\_%')"
                            + " AND NOT EXISTS (SELECT 1 FROM pg_locks l WHERE l.relation = i.indrelid AND l.mode = 'ShareUpdateExclusiveLock'"
                            + " AND l.pid <> pg_backend_pid())")) {
                while (rows.next()) invalid.add(new String[] {rows.getString(1), rows.getString(2)});
            }
            connection.setAutoCommit(true);
            if (!invalid.isEmpty()) {
                // Forget which tables were up to date before dropping anything: if this start fails before rebuilding,
                // the next one still checks every table and builds the index again.
                ensureLedger();
                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("DELETE FROM " + LEDGER + " WHERE changelog_key LIKE 'inputs/%'");
                }
            }
            for (String[] index : invalid) {
                try (var statement = connection.createStatement()) {
                    statement.execute("DROP INDEX CONCURRENTLY IF EXISTS \"" + index[0].replace("\"", "") + "\"");
                }
                resync.add(index[1].toLowerCase(Locale.ROOT));
                log.warn("Dropped the unfinished index {} on {}; it is built again now", index[0], index[1]);
            }
        } catch (Exception exception) {
            log.warn("Could not check for unfinished indexes: {}", exception.getMessage());
        }
    }

    /**
     * Releases Liquibase's lock when a start was killed while holding it: older than {@code minutes}, it cannot belong
     * to a sync still running (index builds of that length are not expected at start). Logged as a warning.
     */
    private static final String MIGRATION_LOCK = "baobab:migrations";

    /**
     * Every server migrates while holding a session lock that PostgreSQL frees the moment that server's connection
     * ends, even when it is killed. So once this one holds it, nobody else is migrating, and a Liquibase lock still
     * marked taken was left by a stopped start: it is cleared at once instead of after the stale-lock wait. Needs a
     * direct connection (or a session pooler), not a transaction pooler, as Liquibase does anyway.
     */
    private void holdMigrationLock(Connection connection) throws SQLException {
        connection.setAutoCommit(true);
        try (Statement statement = connection.createStatement()) {
            // Ask, and wait a second between asks, rather than block: a blocked query holds a snapshot, and another
            // server's CREATE INDEX CONCURRENTLY waits for every snapshot to end, so blocking here could deadlock it.
            long started = System.currentTimeMillis();
            long lastNote = started;
            while (true) {
                boolean held;
                try (var got = statement.executeQuery("SELECT pg_try_advisory_lock(hashtext('" + MIGRATION_LOCK + "'))")) {
                    held = got.next() && got.getBoolean(1);
                }
                if (held) break;
                if (System.currentTimeMillis() - lastNote > 30_000) {
                    lastNote = System.currentTimeMillis();
                    log.info("Waiting for another server to finish updating the database ({} s so far)", (lastNote - started) / 1000);
                }
                try {
                    Thread.sleep(1_000);
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("Stopped while waiting for the database update lock", stop);
                }
            }
            boolean table;
            try (var found = statement.executeQuery("SELECT to_regclass('databasechangeloglock') IS NOT NULL")) {
                table = found.next() && found.getBoolean(1);
            }
            if (table && statement.executeUpdate("UPDATE databasechangeloglock SET locked = FALSE, lockgranted = NULL, lockedby = NULL WHERE locked = TRUE") > 0) {
                log.warn("Released a database migration lock left by a start that stopped before finishing");
            }
        }
    }

    public void releaseStaleLock(long minutes) {
        // On PostgreSQL the lock is stamped in UTC (see runLiquibase) and compared on the database's own clock, so
        // neither a server's zone nor its clock drift matters. H2 is one local process: its stamp is local time.
        boolean postgres = isPostgres();
        String sql = "UPDATE databasechangeloglock SET locked = FALSE, lockgranted = NULL, lockedby = NULL WHERE locked = TRUE AND lockgranted < "
                + (postgres ? "(now() AT TIME ZONE 'UTC') - make_interval(mins => ?)" : "?");
        try (Connection connection = dataSource.getConnection(); var statement = connection.prepareStatement(sql)) {
            if (postgres) {
                statement.setInt(1, (int) Math.min(Integer.MAX_VALUE, minutes));
            } else {
                statement.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now().minusMinutes(minutes)));
            }
            if (statement.executeUpdate() > 0) log.warn("Released a database migration lock older than {} minutes, left by a stopped start", minutes);
        } catch (Exception notThere) {
            // No lock table yet, or another database layout: nothing to release.
        }
    }

    public String databaseShortName() {
        try (Connection connection = dataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            return database.getShortName();
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to resolve database type", exception);
        }
    }
}
