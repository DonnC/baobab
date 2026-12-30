package com.baobab.cli;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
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
        assertThat(module.resolve("src/main/java/com/example/customer_visits/document/package-info.java")).exists();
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
                {"resource_name": "Visit", "table_name": "tabvisit", "fields": [{"fieldname": "customer", "fieldtype": "Data"}]}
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
        Path upload = root.resolve(".baobab/files/a/report.txt");
        Files.createDirectories(upload.getParent());
        Files.writeString(upload, "a confidential report");
        String key = siteKey(workspace);
        char[] passphrase = "a long backup passphrase".toCharArray();

        Path backup = Backups.create(workspace, Database.of(workspace), root.resolve("backups/one"), true, passphrase);
        try (java.util.stream.Stream<Path> stored = Files.walk(backup)) {
            for (Path file : stored.filter(Files::isRegularFile).filter(file -> !file.endsWith(Backups.MANIFEST)).toList()) {
                assertThat(BackupCipher.isEncrypted(file)).as(file.toString()).isTrue();
                assertThat(new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain(key, "tabnote", "confidential");
            }
        }
        sql(workspace, "INSERT INTO tabnote VALUES ('2', 'later')");

        assertThatThrownBy(() -> Backups.restore(workspace, Database.of(workspace), backup, "not the passphrase".toCharArray()))
                .hasMessageContaining("passphrase is not right");
        assertThat(count(workspace, "tabnote")).isEqualTo(2);
        Backups.restore(workspace, Database.of(workspace), backup, passphrase);
        assertThat(count(workspace, "tabnote")).isEqualTo(1);
        assertThat(Files.readString(upload)).isEqualTo("a confidential report");
        try (java.util.stream.Stream<Path> staging = Files.list(root.resolve(".baobab/staging"))) {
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

        Path backup = Backups.create(workspace, root.resolve("backups/one"), true);
        assertThat(backup.resolve("database/" + H2Backup.FILE)).exists();
        sql(workspace, "INSERT INTO tabnote VALUES ('2', 'later')", "CREATE TABLE tablater (id INT)");
        Files.writeString(upload, "changed");
        Files.writeString(root.resolve(".baobab/files/a/new.txt"), "new");

        Backups.restore(workspace, backup);

        assertThat(count(workspace, "tabnote")).isEqualTo(1);
        assertThatThrownBy(() -> count(workspace, "tablater")).isInstanceOf(SQLException.class);
        assertThat(Files.readString(upload)).isEqualTo("original");
        assertThat(root.resolve(".baobab/files/a/new.txt")).doesNotExist();
        assertThat(new SiteKeys(workspace).currentId()).isEqualTo(SiteKeys.id(key));
        // The backup is untouched by the restore, so it can be restored again.
        assertThat(Files.readString(backup.resolve("files/a/report.txt"))).isEqualTo("original");
    }

    @Test
    void aSecondBackupLinksTheFilesThatDidNotChange() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id INT)");
        Path same = root.resolve(".baobab/files/same.pdf"), changed = root.resolve(".baobab/files/changed.pdf");
        Files.createDirectories(same.getParent());
        Files.writeString(same, "unchanged scan");
        Files.writeString(changed, "first version");

        Path first = Backups.create(workspace, root.resolve("backups/first"), true);
        Files.writeString(changed, "second version, longer");
        Files.writeString(root.resolve(".baobab/files/added.pdf"), "added");
        Path second = Backups.create(workspace, root.resolve("backups/second"), true);

        assertThat(Files.isSameFile(first.resolve("files/same.pdf"), second.resolve("files/same.pdf"))).isTrue();
        assertThat(Files.isSameFile(first.resolve("files/changed.pdf"), second.resolve("files/changed.pdf"))).isFalse();
        assertThat(Files.readString(second.resolve("files/changed.pdf"))).isEqualTo("second version, longer");
        assertThat(Backups.manifest(second)).containsEntry("files_linked", 1).containsEntry("files_copied", 2).containsEntry("files_linked_from", "first");
        // Each backup stays complete on its own: removing the first does not touch the second.
        AppSources.delete(first);
        assertThat(Files.readString(second.resolve("files/same.pdf"))).isEqualTo("unchanged scan");
    }

    @Test
    void encryptedBackupsLinkFilesOnlyWithTheSamePassphrase() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id INT)");
        Path scan = root.resolve(".baobab/files/scan.pdf");
        Files.createDirectories(scan.getParent());
        Files.writeString(scan, "scanned");
        char[] passphrase = "a long backup passphrase".toCharArray();

        Path first = Backups.create(workspace, Database.of(workspace), root.resolve("backups/first"), true, passphrase);
        Path second = Backups.create(workspace, Database.of(workspace), root.resolve("backups/second"), true, passphrase);
        Path other = Backups.create(workspace, Database.of(workspace), root.resolve("backups/third"), true, "another long passphrase".toCharArray());

        assertThat(Files.isSameFile(first.resolve("files/scan.pdf.enc"), second.resolve("files/scan.pdf.enc"))).isTrue();
        assertThat(Files.isSameFile(second.resolve("files/scan.pdf.enc"), other.resolve("files/scan.pdf.enc"))).isFalse();
        Files.writeString(scan, "replaced");
        Backups.restore(workspace, Database.of(workspace), second, passphrase);
        assertThat(Files.readString(scan)).isEqualTo("scanned");
    }

    @Test
    void aBackupThatStopsHalfwayLeavesNothingThatLooksFinished() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id INT)");
        Path taken = Files.createDirectories(root.resolve("backups/taken"));
        assertThatThrownBy(() -> Backups.create(workspace, taken, true)).hasMessageContaining("already exists");
        Files.createDirectories(root.resolve("backups/half.partial/files"));
        Path next = Backups.create(workspace, root.resolve("backups/next"), true);
        assertThat(Backups.manifest(next)).doesNotContainKey("files_linked_from");
        assertThat(root.resolve("backups/next.partial")).doesNotExist();
    }

    @Test
    void aBrokenBackupChangesNothing() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id VARCHAR(36) PRIMARY KEY)", "INSERT INTO tabnote VALUES ('1')");
        Path upload = root.resolve(".baobab/files/report.txt");
        Files.createDirectories(upload.getParent());
        Files.writeString(upload, "current");
        Files.createDirectories(root.resolve("broken/files"));
        Files.writeString(root.resolve("broken/files/report.txt"), "from backup");
        Path broken = backupFolder("broken", "CREATE TABLE ok (id INT); THIS IS NOT SQL;", null);

        assertThatThrownBy(() -> Backups.restore(workspace, broken)).hasMessageContaining("could not be loaded");

        assertThat(count(workspace, "tabnote")).isEqualTo(1);
        assertThat(Files.readString(upload)).isEqualTo("current");
        try (var left = Files.list(root.resolve(".baobab/local-db"))) {
            assertThat(left.map(file -> file.getFileName().toString())).allMatch(name -> name.startsWith("baobab."));
        }
    }

    @Test
    void aRestoreRefusesDataWhoseKeyIsMissing() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id INT)");
        Path foreign = backupFolder("foreign", "CREATE TABLE other (id INT);", "0123456789abcdef");
        assertThatThrownBy(() -> Backups.restore(workspace, foreign)).hasMessageContaining("neither the backup nor this site holds");
        assertThat(count(workspace, "tabnote")).isZero();
    }

    @Test
    void aSingleFileBackupFromAnEarlierVersionIsRefusedWithWhatToDo() throws Exception {
        Workspace workspace = workspace();
        Path old = Files.writeString(root.resolve("baobab-20261201.zip"), "PK");
        assertThatThrownBy(() -> Backups.restore(workspace, old)).hasMessageContaining("earlier Baobab");
    }

    /** A hand-made backup folder holding {@code sql} as its H2 database. */
    private Path backupFolder(String name, String sql, String keyId) throws IOException {
        Path folder = Files.createDirectories(root.resolve(name + "/database"));
        try (OutputStream out = new java.util.zip.GZIPOutputStream(Files.newOutputStream(folder.resolve(H2Backup.FILE)))) {
            out.write(sql.getBytes());
        }
        Files.writeString(folder.resolveSibling(Backups.MANIFEST), "{\"scope\": \"baobab-snapshot\", \"format\": 2, \"database\": \"h2\", \"files_included\": "
                + Files.exists(root.resolve(name + "/files")) + (keyId != null ? ", \"secret_key_id\": \"" + keyId + "\"" : "") + "}");
        return folder.getParent();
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
