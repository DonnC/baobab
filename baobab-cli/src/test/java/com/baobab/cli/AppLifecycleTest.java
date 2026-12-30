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
        String key = siteKey(workspace);
        char[] passphrase = "a long backup passphrase".toCharArray();

        Path archive = Backups.create(workspace, Database.of(workspace), root.resolve("backup.zip.enc"), true, passphrase);
        assertThat(BackupCipher.isEncrypted(archive)).isTrue();
        assertThat(new String(Files.readAllBytes(archive), java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain(key, "keys/", "tabnote");
        sql(workspace, "INSERT INTO tabnote VALUES ('2', 'later')");

        assertThatThrownBy(() -> Backups.restore(workspace, Database.of(workspace), archive, "not the passphrase".toCharArray()))
                .hasMessageContaining("passphrase is not right");
        assertThat(count(workspace, "tabnote")).isEqualTo(2);
        Backups.restore(workspace, Database.of(workspace), archive, passphrase);
        assertThat(count(workspace, "tabnote")).isEqualTo(1);
        try (java.util.stream.Stream<Path> staging = Files.list(root.resolve(".baobab/staging"))) {
            assertThat(staging.map(Path::getFileName).map(Path::toString)).noneMatch(name -> name.startsWith("decrypted-"));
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

        Path archive = Backups.create(workspace, root.resolve("backup.zip"), true);
        sql(workspace, "INSERT INTO tabnote VALUES ('2', 'later')", "CREATE TABLE tablater (id INT)");
        Files.writeString(upload, "changed");
        Files.writeString(root.resolve(".baobab/files/a/new.txt"), "new");

        Backups.restore(workspace, archive);

        assertThat(count(workspace, "tabnote")).isEqualTo(1);
        assertThatThrownBy(() -> count(workspace, "tablater")).isInstanceOf(SQLException.class);
        assertThat(Files.readString(upload)).isEqualTo("original");
        assertThat(root.resolve(".baobab/files/a/new.txt")).doesNotExist();
        assertThat(new SiteKeys(workspace).currentId()).isEqualTo(SiteKeys.id(key));
    }

    @Test
    void aBrokenBackupChangesNothing() throws Exception {
        Workspace workspace = workspace();
        sql(workspace, "CREATE TABLE tabnote (id VARCHAR(36) PRIMARY KEY)", "INSERT INTO tabnote VALUES ('1')");
        Path upload = root.resolve(".baobab/files/report.txt");
        Files.createDirectories(upload.getParent());
        Files.writeString(upload, "current");
        Path broken = root.resolve("broken.zip");
        try (OutputStream out = Files.newOutputStream(broken); ZipOutputStream archive = new ZipOutputStream(out)) {
            archive.putNextEntry(new ZipEntry("dump.sql"));
            archive.write("CREATE TABLE ok (id INT); THIS IS NOT SQL;".getBytes());
            archive.closeEntry();
            archive.putNextEntry(new ZipEntry(".baobab/files/report.txt"));
            archive.write("from backup".getBytes());
            archive.closeEntry();
        }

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
        Path archive = root.resolve("foreign.zip");
        try (OutputStream out = Files.newOutputStream(archive); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("b.sql"));
            zip.write("CREATE TABLE other (id INT);".getBytes());
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("b.json"));
            zip.write("{\"scope\": \"baobab-snapshot\", \"secret_key_id\": \"0123456789abcdef\"}".getBytes());
            zip.closeEntry();
        }
        assertThatThrownBy(() -> Backups.restore(workspace, archive)).hasMessageContaining("neither the backup nor this site holds");
        assertThat(count(workspace, "tabnote")).isZero();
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
