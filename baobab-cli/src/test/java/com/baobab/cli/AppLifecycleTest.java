package com.baobab.cli;

import com.baobab.core.backup.BackupTar;
import com.baobab.core.backup.H2Backup;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.github.luben.zstd.ZstdInputStream;
import com.github.luben.zstd.ZstdOutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Create, install, uninstall, back up and restore against a throwaway workspace with a real H2 database. */
class AppLifecycleTest {

    @TempDir
    Path root;

    private Workspace workspace() throws IOException {
        Files.writeString(root.resolve("pom.xml"), "<project><artifactId>baobab-parent</artifactId>\n<version>0.1.0</version></project>");
        Files.createDirectories(root.resolve("baobab-core"));
        Path settings = root.resolve("baobab-server/src/main/resources/application-local.yml");
        Files.createDirectories(settings.getParent());
        Files.writeString(settings, """
                baobab:
                  datasource:
                    url: jdbc:h2:file:./.baobab/local-db/baobab;MODE=PostgreSQL;DB_CLOSE_ON_EXIT=FALSE
                    username: sa
                    password: ""
                """);
        Files.createDirectories(root.resolve(".baobab"));
        return new Workspace(root);
    }

    private AppTemplate template(String name, List<BaobabAppManifest> needs) {
        return new AppTemplate(name, AppTemplate.slug(name), "For tests", "com.example." + AppTemplate.slug(name).replace('-', '_'),
                name, "DonnC Lab", "donnclab@gmail.com", needs);
    }

    private void sql(Workspace workspace, String... statements) throws SQLException {
        try (Connection connection = DriverManager.getConnection(Database.of(workspace).url(), "sa", "");
             Statement statement = connection.createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }

    private long count(Workspace workspace, String table) throws SQLException {
        try (Connection connection = Database.of(workspace).connect(); Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    @Test
    void createWritesAnAppWithItsOwnerAndRecordsIt() throws IOException {
        Workspace workspace = workspace();
        Path module = template("Customer Visits", List.of()).write(workspace);
        Apps.install(workspace, Apps.read(module), false);

        BaobabAppManifest app = Apps.read(module);
        assertThat(app.appId()).isEqualTo("customer-visits");
        assertThat(app.artifactId()).isEqualTo("baobab-customer-visits");
        assertThat(app.authorEmail()).isEqualTo("donnclab@gmail.com");
        assertThat(Files.readString(module.resolve("pom.xml"))).contains("<artifactId>baobab-customer-visits</artifactId>", "<version>0.1.0</version>");
        assertThat(module.resolve("src/main/java/com/example/customer_visits/document/.gitkeep")).exists();
        assertThat(module.resolve("src/main/java/com/example/customer_visits/document/package-info.java")).doesNotExist();
        assertThat(workspace.loadedApps()).extracting(InstalledAppEntry::appId).containsExactly("customer-visits");
        assertThatThrownBy(() -> template("Customer Visits", List.of()).write(workspace)).isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void anAppTurnedOffStaysInstalledAndComesBackAsItWas() throws IOException {
        Workspace workspace = workspace();
        Path visits = template("Customer Visits", List.of()).write(workspace);
        Apps.install(workspace, Apps.read(visits), true);
        assertThat(Apps.setEnabled(workspace, "customer-visits", false)).isTrue();
        // It stays loaded, so turning it on again needs no restart; the server keeps it closed while it is off.
        assertThat(workspace.loadedApps()).extracting(InstalledAppEntry::appId).containsExactly("customer-visits");
        assertThat(Apps.state(workspace).apps()).singleElement().satisfies(entry -> {
            assertThat(entry.installed()).isTrue();
            assertThat(entry.enabled()).isFalse();
            assertThat(entry.sampleData()).isTrue();
        });
        assertThat(Apps.setEnabled(workspace, "customer-visits", false)).isFalse();
        assertThat(Apps.setEnabled(workspace, "customer-visits", true)).isTrue();
        assertThat(workspace.loadedApps()).extracting(InstalledAppEntry::appId).containsExactly("customer-visits");
        assertThatThrownBy(() -> Apps.setEnabled(workspace, "no-such-app", false)).hasMessageContaining("not installed");
    }

    @Test
    void anAppNeedsAnAuthorAndAValidEmail() {
        assertThatThrownBy(() -> new AppTemplate("X", "x", "", "com.example.x", "X", "Unknown", "a@b.co", List.of()))
                .hasMessageContaining("author");
        assertThatThrownBy(() -> new AppTemplate("X", "x", "", "com.example.x", "X", "A", "not-an-email", List.of()))
                .hasMessageContaining("email");
        assertThatThrownBy(() -> new AppTemplate("X", "x", "", "com..x", "X", "A", "a@b.co", List.of()))
                .hasMessageContaining("Java package");
        assertThatThrownBy(() -> AppTemplate.slug("123")).hasMessageContaining("start with a letter");
    }

    @Test
    void installFromAZipChecksTheAppsItNeeds() throws IOException {
        Workspace workspace = workspace();
        Path elsewhere = Files.createDirectories(root.resolve("elsewhere"));
        Workspace other = new Workspace(elsewhere);
        Files.writeString(elsewhere.resolve("pom.xml"), Files.readString(root.resolve("pom.xml")));
        Path customer = template("Customer", List.of()).write(other);
        Path visits = template("Visits", List.of(Apps.read(customer))).write(other);

        assertThatThrownBy(() -> AppSources.fetch(workspace, zip(visits).toString(), null))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("visits requires customer >=0.1.0");

        Path installed = AppSources.fetch(workspace, zip(customer).toString(), null);
        Apps.install(workspace, Apps.read(installed), false);
        assertThat(installed).isEqualTo(workspace.apps().resolve("baobab-customer"));
        Path second = AppSources.fetch(workspace, zip(visits).toString(), null);
        Apps.install(workspace, Apps.read(second), false);
        assertThat(workspace.loadedApps()).extracting(InstalledAppEntry::appId).containsExactly("customer", "visits");

        assertThatThrownBy(() -> AppSources.fetch(workspace, zip(customer).toString(), null)).hasMessageContaining("already in");
        assertThatThrownBy(() -> Apps.requireDependencies(Apps.without(Apps.enabled(workspace), "customer"), ""))
                .hasMessageContaining("visits requires customer");
    }

    @Test
    void anAppInstallsByNameFromACatalogAtTheVersionAsked() throws Exception {
        Workspace workspace = workspace();
        Path elsewhere = Files.createDirectories(root.resolve("elsewhere"));
        Files.writeString(elsewhere.resolve("pom.xml"), Files.readString(root.resolve("pom.xml")));
        Path customer = template("Customer", List.of()).write(new Workspace(elsewhere));
        // A repository holding several apps, the customer app in apps/customer, tagged v1.
        Path repository = Files.createDirectories(root.resolve("suite"));
        AppSources.copyTree(customer, Files.createDirectories(repository.resolve("apps/customer")));
        AppSources.delete(repository.resolve("apps/customer/.git"));
        for (List<String> command : List.of(List.of("git", "init", "-q"), List.of("git", "add", "."),
                List.of("git", "-c", "user.name=t", "-c", "user.email=t@example.com", "commit", "-qm", "apps"), List.of("git", "tag", "v1"))) {
            assertThat(new ProcessBuilder(command).directory(repository.toFile()).inheritIO().start().waitFor()).isZero();
        }
        Path catalog = Files.writeString(root.resolve("catalog.json"), """
                {"apps": [{"name": "customer", "label": "Customer", "versions": [
                  {"version": "0.1.0", "git": "%s", "tag": "v1", "path": "apps/customer"},
                  {"version": "0.0.9", "zip": "https://example.com/customer-0.0.9.zip"}]}]}
                """.formatted(repository.toUri()));

        assertThatThrownBy(() -> AppSources.fromCatalog(workspace, "customer", "2.0.0", catalog.toString()))
                .hasMessageContaining("has no version 2.0.0").hasMessageContaining("0.1.0, 0.0.9");
        assertThatThrownBy(() -> AppSources.fromCatalog(workspace, "customer", "0.0.9", catalog.toString()))
                .hasMessageContaining("no SHA-256");
        assertThatThrownBy(() -> AppSources.fromCatalog(workspace, "billing", null, catalog.toString()))
                .hasMessageContaining("no app named billing");

        Path installed = AppSources.fromCatalog(workspace, "customer", null, catalog.toString());
        assertThat(installed).isEqualTo(workspace.apps().resolve("baobab-customer"));
        assertThat(Apps.read(installed).appId()).isEqualTo("customer");
        assertThat(AppCatalog.named("customer@0.1.0").orElseThrow()).containsExactly("customer", "0.1.0");
        assertThat(AppCatalog.named("./customer")).isEmpty();
        assertThat(AppCatalog.compareVersions("1.10.0", "1.9.2")).isPositive();
    }

    @Test
    void aZipCannotWriteOutsideItsFolder() throws IOException {
        Path zip = root.resolve("evil.zip");
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream archive = new ZipOutputStream(out)) {
            archive.putNextEntry(new ZipEntry("../escaped.txt"));
            archive.write(1);
            archive.closeEntry();
        }
        assertThatThrownBy(() -> AppSources.extract(zip, root.resolve("target"))).hasMessageContaining("outside its folder");
        assertThat(root.resolve("escaped.txt")).doesNotExist();
    }

    @Test
    void uninstallRemovesTheAppsTablesAndRecords() throws Exception {
        Workspace workspace = workspace();
        Path module = template("Visits", List.of()).write(workspace);
        Apps.install(workspace, Apps.read(module), false);
        Path metadata = module.resolve("src/main/resources/baobab/metadata/Visit.bresource.json");
        Files.writeString(metadata, """
                {"resource_name": "Visit", "fields": [{"fieldname": "customer", "fieldtype": "Data"}]}
                """);
        sql(workspace, "CREATE TABLE tabvisit (id VARCHAR(36) PRIMARY KEY, customer VARCHAR(140))",
                "INSERT INTO tabvisit VALUES ('1', 'Acme')",
                "CREATE TABLE tabcomment (id VARCHAR(36) PRIMARY KEY, reference_type VARCHAR(140))",
                "INSERT INTO tabcomment VALUES ('a', 'Visit'), ('b', 'Task')");

        Map<String, Object> report = AppPurge.purge(workspace, module, Apps.read(module));
        Apps.uninstall(workspace, "visits");

        assertThat(AppPurge.describe(report)).contains("1 tables");
        assertThat(count(workspace, "tabcomment")).isEqualTo(1);
        assertThatThrownBy(() -> count(workspace, "tabvisit")).isInstanceOf(SQLException.class);
        assertThat(workspace.loadedApps()).isEmpty();
        assertThat(module).exists();
    }

    @Test
    void anEncryptedBackupHidesItsKeysAndRestoresWithItsPassphrase() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id VARCHAR(36) PRIMARY KEY, body VARCHAR(140))", "INSERT INTO tabnote VALUES ('1', 'kept')");
        Path upload = root.resolve(".baobab/files/a/confidential-report.txt");
        Files.createDirectories(upload.getParent());
        Files.writeString(upload, "a confidential report");
        String key = siteKey(workspace);
        char[] passphrase = "a long backup passphrase".toCharArray();

        Path backup = Backups.create(workspace, Database.of(workspace), root.resolve("backups"), true, passphrase);
        assertThat(backup.getFileName().toString()).endsWith(".tar.zst");
        String plain = new String(new ZstdInputStream(Files.newInputStream(backup)).readAllBytes(), StandardCharsets.ISO_8859_1);
        assertThat(plain).doesNotContain(key, "tabnote", "confidential");
        sql(workspace, "INSERT INTO tabnote VALUES ('2', 'later')");

        assertThatThrownBy(() -> Backups.restore(workspace, Database.of(workspace), backup, "not the passphrase".toCharArray()))
                .hasMessageContaining("passphrase is not right");
        assertThat(count(workspace, "tabnote")).isEqualTo(2);
        Backups.restore(workspace, Database.of(workspace), backup, passphrase);
        assertThat(count(workspace, "tabnote")).isEqualTo(1);
        assertThat(Files.readString(upload)).isEqualTo("a confidential report");
        try (Stream<Path> staging = Files.list(root.resolve(".baobab/staging"))) {
            assertThat(staging).isEmpty();
        }
    }

    @Test
    void aBackupRestoresTheDatabaseFilesAndKeys() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id VARCHAR(36) PRIMARY KEY, body VARCHAR(140))", "INSERT INTO tabnote VALUES ('1', 'kept')");
        Path upload = root.resolve(".baobab/files/a/report.txt");
        Files.createDirectories(upload.getParent());
        Files.writeString(upload, "original");
        String key = siteKey(workspace);

        Path backup = Backups.create(workspace, null, true);
        assertThat(backup.getParent()).isEqualTo(root.resolve(".baobab/backups"));
        sql(workspace, "INSERT INTO tabnote VALUES ('2', 'later')", "CREATE TABLE tablater (id INT)");
        Files.writeString(upload, "changed");
        Files.writeString(root.resolve(".baobab/files/a/new.txt"), "new");

        Backups.restore(workspace, backup);

        assertThat(count(workspace, "tabnote")).isEqualTo(1);
        assertThatThrownBy(() -> count(workspace, "tablater")).isInstanceOf(SQLException.class);
        assertThat(Files.readString(upload)).isEqualTo("original");
        assertThat(root.resolve(".baobab/files/a/new.txt")).doesNotExist();
        assertThat(new SiteKeys(workspace).currentId()).isEqualTo(SiteKeys.id(key));
    }

    @Test
    void aSecondBackupHoldsOnlyTheChangedFilesAndRestoresAll() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id INT)");
        Path same = root.resolve(".baobab/files/same.pdf"), changed = root.resolve(".baobab/files/changed.pdf");
        Files.createDirectories(same.getParent());
        Files.writeString(same, "unchanged scan");
        Files.writeString(changed, "first version");

        Path first = Backups.create(workspace, null, true);
        Files.writeString(changed, "second version, longer");
        Path second = Backups.create(workspace, null, true);
        assertThat(Backups.manifestOf(second).filesInArchive()).isEqualTo(1);
        assertThat(Backups.manifestOf(second).needs()).containsExactly(Backups.manifestOf(first).name());
        Path everything = Backups.create(workspace, Database.of(workspace), null, true, null, true);
        assertThat(Backups.manifestOf(everything).filesFull()).isTrue();

        Files.writeString(same, "damaged");
        Backups.restore(workspace, second);
        assertThat(Files.readString(same)).isEqualTo("unchanged scan");
        assertThat(Files.readString(changed)).isEqualTo("second version, longer");

        Files.delete(first);
        assertThatThrownBy(() -> Backups.restore(workspace, second)).hasMessageContaining(first.getFileName() + " is missing");
        assertThat(Files.readString(changed)).isEqualTo("second version, longer");
    }

    @Test
    void aBrokenBackupChangesNothing() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id VARCHAR(36) PRIMARY KEY)", "INSERT INTO tabnote VALUES ('1')");
        Path upload = root.resolve(".baobab/files/report.txt");
        Files.createDirectories(upload.getParent());
        Files.writeString(upload, "current");
        Path broken = archive("broken", "CREATE TABLE ok (id INT); THIS IS NOT SQL;", null, Map.of("report.txt", "from backup"));

        assertThatThrownBy(() -> Backups.restore(workspace, broken)).hasMessageContaining("could not be loaded");

        assertThat(count(workspace, "tabnote")).isEqualTo(1);
        assertThat(Files.readString(upload)).isEqualTo("current");
        try (var left = Files.list(root.resolve(".baobab/local-db"))) {
            assertThat(left.map(file -> file.getFileName().toString())).allMatch(name -> name.startsWith("baobab."));
        }
    }

    @Test
    void aCutOffBackupChangesNothing() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id INT)", "INSERT INTO tabnote VALUES (1)");
        Path backup = Backups.create(workspace, null, true);
        byte[] bytes = Files.readAllBytes(backup);
        Files.write(backup, Arrays.copyOf(bytes, bytes.length / 2));
        sql(workspace, "INSERT INTO tabnote VALUES (2)");
        assertThatThrownBy(() -> Backups.restore(workspace, backup)).isInstanceOf(RuntimeException.class);
        assertThat(count(workspace, "tabnote")).isEqualTo(2);
    }

    @Test
    void aRestoreRefusesDataWhoseKeyIsMissing() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id INT)");
        Path foreign = archive("foreign", "CREATE TABLE other (id INT);", "0123456789abcdef", Map.of());
        assertThatThrownBy(() -> Backups.restore(workspace, foreign)).hasMessageContaining("neither the backup nor this site holds");
        assertThat(count(workspace, "tabnote")).isZero();
    }

    @Test
    void aZipBackupFromAnEarlierVersionIsRefusedWithWhatToDo() throws Exception {
        Workspace workspace = workspace();
        Path old = Files.writeString(root.resolve("baobab-20261201.zip"), "PK");
        assertThatThrownBy(() -> Backups.restore(workspace, old)).hasMessageContaining("earlier Baobab");
    }

    /** A hand-made archive holding {@code sql} as its H2 database and {@code files} as its uploads. */
    private Path archive(String name, String sql, String keyId, Map<String, String> files) throws IOException {
        Path archive = root.resolve(name + ".tar.zst");
        ByteArrayOutputStream dump = new ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(dump)) {
            out.write(sql.getBytes());
        }
        ByteArrayOutputStream index = new ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(index)) {
            for (var file : new TreeMap<>(files).entrySet()) out.write((name + "\t" + file.getValue().length() + "\t1000\t" + file.getKey() + "\n").getBytes());
        }
        String manifest = "{\"scope\": \"baobab-backup\", \"format\": 2, \"name\": \"" + name + "\", \"created_at\": \"2026-12-30T00:00:00Z\", "
                + "\"database\": \"h2\", \"files_included\": " + !files.isEmpty() + ", \"files_full\": true, \"files_total\": " + files.size()
                + (keyId != null ? ", \"secret_key_id\": \"" + keyId + "\"" : "") + "}";
        try (BackupTar.Writer tar = new BackupTar.Writer(new ZstdOutputStream(Files.newOutputStream(archive)))) {
            entry(tar, "manifest.json", manifest.getBytes());
            entry(tar, "files.index", index.toByteArray());
            entry(tar, "database/" + H2Backup.FILE, dump.toByteArray());
            for (var file : new TreeMap<>(files).entrySet()) entry(tar, "files/" + file.getKey(), file.getValue().getBytes());
        }
        return archive;
    }

    private static void entry(BackupTar.Writer tar, String name, byte[] bytes) throws IOException {
        try (OutputStream out = tar.entry(name, bytes.length, 1_000_000L)) {
            out.write(bytes);
        }
    }

    private String siteKey(Workspace workspace) throws IOException {
        Path folder = Files.createDirectories(workspace.dataDir().resolve("keys"));
        String material = Base64.getEncoder().encodeToString(new byte[32]);
        Path file = Files.writeString(folder.resolve("site.key"), material + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        return material;
    }

    private Path zip(Path module) throws IOException {
        Path zip = root.resolve(module.getFileName() + "-" + System.nanoTime() + ".zip");
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream archive = new ZipOutputStream(out);
             var files = Files.walk(module)) {
            for (Path file : files.filter(Files::isRegularFile).filter(f -> !f.toString().contains("/.git/")).toList()) {
                archive.putNextEntry(new ZipEntry(module.getFileName() + "/" + module.relativize(file)));
                Files.copy(file, archive);
                archive.closeEntry();
            }
        }
        return zip;
    }
}
