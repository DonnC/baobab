package com.baobab.cli;

import com.baobab.core.backup.BackupArchive;
import com.baobab.core.backup.BackupTar;
import com.github.luben.zstd.ZstdInputStream;
import com.github.luben.zstd.ZstdOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Backup and restore against a real PostgreSQL, which they replace entirely: point BAOBAB_IMPORT_TEST_URL at a
 * throwaway database (with BAOBAB_IMPORT_TEST_USERNAME and _PASSWORD, a role that may create databases). The
 * PostgreSQL tools are used from PATH when they match the server, otherwise from a postgres container.
 */
@EnabledIfEnvironmentVariable(named = "BAOBAB_IMPORT_TEST_URL", matches = "jdbc:postgresql:.*")
class BackupPostgresTest {

    @TempDir
    Path root;

    private Workspace workspace;
    private Database database;

    @BeforeEach
    void throwawayDatabase() throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        Files.createDirectories(root.resolve(".baobab"));
        workspace = new Workspace(root);
        database = new Database(System.getenv("BAOBAB_IMPORT_TEST_URL"), env("BAOBAB_IMPORT_TEST_USERNAME"), env("BAOBAB_IMPORT_TEST_PASSWORD"));
        for (String left : databases("%\\_restore\\_%")) admin("DROP DATABASE IF EXISTS \"" + left + "\"");
        for (String left : databases("%\\_before\\_restore\\_%")) admin("DROP DATABASE IF EXISTS \"" + left + "\"");
        sql(database, "DROP SCHEMA IF EXISTS public CASCADE", "CREATE SCHEMA public",
                "CREATE TABLE tabparent (id INT PRIMARY KEY, label TEXT)",
                "CREATE TABLE tabchild (id INT PRIMARY KEY, parent INT REFERENCES tabparent(id))",
                "CREATE INDEX tabchild_parent ON tabchild (parent)",
                "INSERT INTO tabparent VALUES (1, 'kept')",
                "INSERT INTO tabchild SELECT n, 1 FROM generate_series(1, 5000) n");
    }

    @Test
    void aBackupPutsTheDatabaseBackAsItWasAndKeepsTheReplacedOne() throws Exception {
        Path backup = Backups.create(workspace, database, root.resolve("backups"), true);
        assertThat(BackupArchive.names(backup)).contains("database/postgres/toc.dat");
        sql(database, "UPDATE tabparent SET label = 'changed'", "DELETE FROM tabchild WHERE id > 10", "CREATE TABLE tablater (id INT)");

        Backups.restore(workspace, database, backup);

        assertThat(value(database, "SELECT label FROM tabparent")).isEqualTo("kept");
        assertThat(value(database, "SELECT COUNT(*) FROM tabchild")).isEqualTo("5000");
        assertThat(value(database, "SELECT COUNT(*) FROM pg_indexes WHERE indexname = 'tabchild_parent'")).isEqualTo("1");
        assertThat(value(database, "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'tablater'")).isEqualTo("0");
        // The database it replaced is kept under another name until someone drops it.
        List<String> kept = databases("%\\_before\\_restore\\_%");
        assertThat(kept).hasSize(1);
        assertThat(value(at(kept.getFirst()), "SELECT label FROM tabparent")).isEqualTo("changed");
    }

    @Test
    void aDumpThatFailsHalfwayChangesNothingAndLeavesNoHalfLoadedDatabase() throws Exception {
        Path backup = spoilTableData(Backups.create(workspace, database, root.resolve("backups"), true));
        sql(database, "CREATE TABLE tablater (id INT)");

        assertThatThrownBy(() -> Backups.restore(workspace, database, backup)).hasMessageContaining("pg_restore");

        assertThat(value(database, "SELECT COUNT(*) FROM tabchild")).isEqualTo("5000");
        assertThat(value(database, "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'tablater'")).isEqualTo("1");
        assertThat(databases("%\\_restore\\_%")).isEmpty();
    }

    @Test
    void aRoleThatMayNotCreateDatabasesRestoresInPlaceInOneTransaction() throws Exception {
        String name = "baobab_owned_" + Long.toHexString(System.nanoTime());
        admin("DROP ROLE IF EXISTS baobab_owner_only", "CREATE ROLE baobab_owner_only LOGIN PASSWORD 'check' NOCREATEDB NOSUPERUSER",
                "CREATE DATABASE " + name + " OWNER baobab_owner_only");
        try {
            Database owned = new Database(at(name).url(), "baobab_owner_only", "check");
            sql(owned, "DROP SCHEMA IF EXISTS public CASCADE", "CREATE SCHEMA public", "CREATE TABLE tabnote (id INT PRIMARY KEY)", "INSERT INTO tabnote VALUES (1)");
            Path backup = Backups.create(workspace, owned, root.resolve("backups"), true);
            sql(owned, "INSERT INTO tabnote VALUES (2)", "CREATE TABLE tablater (id INT)");

            Backups.restore(workspace, owned, backup);

            assertThat(value(owned, "SELECT COUNT(*) FROM tabnote")).isEqualTo("1");
            assertThat(value(owned, "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'tablater'")).isEqualTo("0");
        } finally {
            admin("DROP DATABASE IF EXISTS " + name + " WITH (FORCE)", "DROP ROLE IF EXISTS baobab_owner_only");
        }
    }

    @Test
    void aRestoreRefusesWhileSomethingIsStillConnected() throws Exception {
        Path backup = Backups.create(workspace, database, root.resolve("backups"), true);
        try (Connection stillOpen = database.connect()) {
            assertThatThrownBy(() -> Backups.restore(workspace, database, backup)).hasMessageContaining("other connection");
        }
        assertThat(value(database, "SELECT COUNT(*) FROM tabchild")).isEqualTo("5000");
        assertThat(databases("%\\_restore\\_%")).isEmpty();
    }

    @Test
    void anEncryptedBackupRestoresWithItsPassphrase() throws Exception {
        char[] passphrase = "a long backup passphrase".toCharArray();
        Path backup = Backups.create(workspace, database, root.resolve("backups"), true, passphrase);
        assertThat(BackupArchive.names(backup)).filteredOn(name -> name.startsWith("database/"))
                .isNotEmpty().allMatch(name -> name.endsWith(".enc"));
        sql(database, "UPDATE tabparent SET label = 'changed'");
        Backups.restore(workspace, database, backup, passphrase);
        assertThat(value(database, "SELECT label FROM tabparent")).isEqualTo("kept");
    }

    /** A copy of {@code archive} whose table data files hold junk, so pg_restore fails part way. */
    private Path spoilTableData(Path archive) throws Exception {
        Path spoiled = archive.resolveSibling("spoiled-" + archive.getFileName());
        try (var reader = new BackupTar.Reader(new ZstdInputStream(Files.newInputStream(archive)));
             var writer = new BackupTar.Writer(new ZstdOutputStream(Files.newOutputStream(spoiled)))) {
            for (var entry = reader.next(); entry != null; entry = reader.next()) {
                byte[] bytes = entry.stream().readAllBytes();
                if (entry.name().startsWith("database/postgres/") && !entry.name().endsWith("toc.dat")) bytes = "not a table".getBytes();
                try (var out = writer.entry(entry.name(), bytes.length, entry.modifiedMillis())) {
                    out.write(bytes);
                }
            }
        }
        return spoiled;
    }

    /** The same server, another database. */
    private Database at(String name) {
        String url = database.url();
        int slash = url.indexOf('/', "jdbc:postgresql://".length());
        int query = url.indexOf('?', slash);
        return new Database(url.substring(0, slash + 1) + name + (query < 0 ? "" : url.substring(query)), database.username(), database.password());
    }

    private void admin(String... statements) throws SQLException {
        sql(at("postgres"), statements);
    }

    private List<String> databases(String like) throws SQLException {
        List<String> names = new ArrayList<>();
        try (Connection connection = at("postgres").connect(); Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT datname FROM pg_database WHERE datname LIKE '" + like + "' ORDER BY datname")) {
            while (rows.next()) names.add(rows.getString(1));
        }
        return names;
    }

    private static void sql(Database database, String... statements) throws SQLException {
        try (Connection connection = DriverManager.getConnection(database.url(), database.username(), database.password());
             Statement statement = connection.createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }

    private static String value(Database database, String query) throws SQLException {
        try (Connection connection = DriverManager.getConnection(database.url(), database.username(), database.password());
             Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(query)) {
            rows.next();
            return rows.getString(1);
        }
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return value == null ? "" : value;
    }
}
