package com.baobab.cli;

import com.baobab.cli.support.Shell;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Backup and restore against a real PostgreSQL, which they replace entirely: point BAOBAB_IMPORT_TEST_URL at a
 * throwaway database (with BAOBAB_IMPORT_TEST_USERNAME and _PASSWORD), with pg_dump and psql on PATH.
 */
@EnabledIfEnvironmentVariable(named = "BAOBAB_IMPORT_TEST_URL", matches = "jdbc:postgresql:.*")
class BackupPostgresTest {

    @TempDir
    Path root;

    private Workspace workspace;
    private Database database;

    @BeforeEach
    void throwawayDatabase() throws Exception {
        assumeTrue(Shell.find("pg_dump").isPresent() && Shell.find("psql").isPresent(), "pg_dump and psql are needed");
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        Files.createDirectories(root.resolve(".baobab"));
        workspace = new Workspace(root);
        database = new Database(System.getenv("BAOBAB_IMPORT_TEST_URL"), env("BAOBAB_IMPORT_TEST_USERNAME"), env("BAOBAB_IMPORT_TEST_PASSWORD"));
        sql("DROP SCHEMA IF EXISTS public CASCADE", "CREATE SCHEMA public",
                "CREATE TABLE tabparent (id INT PRIMARY KEY, label TEXT)",
                "CREATE TABLE tabchild (id INT PRIMARY KEY, parent INT REFERENCES tabparent(id))",
                "INSERT INTO tabparent VALUES (1, 'kept')",
                "INSERT INTO tabchild SELECT n, 1 FROM generate_series(1, 5000) n");
    }

    @Test
    void aBackupPutsTheDatabaseBackAsItWas() throws Exception {
        Path archive = Backups.create(workspace, database, root.resolve("pg.zip"), true);
        sql("UPDATE tabparent SET label = 'changed'", "DELETE FROM tabchild WHERE id > 10", "CREATE TABLE tablater (id INT)");

        Backups.restore(workspace, database, archive);

        assertThat(value("SELECT label FROM tabparent")).isEqualTo("kept");
        assertThat(value("SELECT COUNT(*) FROM tabchild")).isEqualTo("5000");
        assertThat(value("SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'tablater'")).isEqualTo("0");
    }

    @Test
    void aDumpThatFailsHalfwayChangesNothing() throws Exception {
        Path broken = root.resolve("broken.zip");
        try (OutputStream out = Files.newOutputStream(broken); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("broken.sql"));
            zip.write("CREATE TABLE tabnew (id INT);\nTHIS IS NOT SQL;\n".getBytes());
            zip.closeEntry();
        }
        assertThatThrownBy(() -> Backups.restore(workspace, database, broken)).hasMessageContaining("psql failed");
        assertThat(value("SELECT COUNT(*) FROM tabchild")).isEqualTo("5000");
        assertThat(value("SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'tabnew'")).isEqualTo("0");
    }

    private void sql(String... statements) throws SQLException {
        try (Connection connection = database.connect(); Statement statement = connection.createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }

    private String value(String query) throws SQLException {
        try (Connection connection = database.connect(); Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(query)) {
            rows.next();
            return rows.getString(1);
        }
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return value == null ? "" : value;
    }
}
