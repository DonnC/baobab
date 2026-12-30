package com.baobab.cli;

import com.baobab.core.exception.BaobabValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A server folder: built app packages installed into it, and the move to a newer runtime download. */
class ServerFolderTest {

    @TempDir
    Path temporary;

    /** A server folder on {@code version}, with a local database so backups work, and a port nothing listens on. */
    private Path serverFolder(Path root, String version) throws IOException {
        Files.createDirectories(root.resolve("baobab-server"));
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(root.resolve("baobab-server/server.jar")))) {
            zip.putNextEntry(new ZipEntry("BOOT-INF/lib/baobab-core-" + version + ".jar"));
            zip.closeEntry();
        }
        Files.createDirectories(root.resolve("config"));
        Files.writeString(root.resolve("config/baobab.properties"), """
                server.port=1
                baobab.datasource.url=jdbc:h2:file:./.baobab/local-db/baobab;MODE=PostgreSQL
                baobab.datasource.username=sa
                baobab.datasource.password=
                """);
        Files.createDirectories(root.resolve("desk/browser"));
        RuntimeLayout.writeArguments(new Workspace(root, root));
        return root;
    }

    /** A built app package, as baobab app build writes it. */
    private Path appPackage(String builtWith) throws IOException {
        Path zip = temporary.resolve("baobab-task-0.1.0.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("baobab-task/baobab-app.json"));
            out.write(RuntimeLayoutTest.MANIFEST.replace("\"description\"", "\"baobab_version\": \"" + builtWith + "\", \"description\"").getBytes());
            for (String jar : new String[]{"baobab-task/lib/baobab-task-0.1.0.jar", "baobab-task/lib/extra-lib-1.0.jar"}) {
                out.putNextEntry(new ZipEntry(jar));
                out.write(new byte[]{0});
            }
        }
        return zip;
    }

    @Test
    void installsABuiltAppPackageWhateverBaobabItWasBuiltWith() throws IOException {
        Path root = serverFolder(temporary.resolve("server"), "0.3.0");
        Workspace server = Workspace.lookup(root);
        assertThat(server.isServer()).isTrue();
        assertThat(server.frameworkVersion()).isEqualTo("0.3.0");

        // Built with a newer Baobab than the server: shown, not refused.
        AppPackage.install(server, appPackage("0.4.0"), false);

        assertThat(root.resolve("baobab-apps/baobab-task/lib/baobab-task-0.1.0.jar")).exists();
        assertThat(server.loadedApps()).extracting(app -> app.appId()).containsExactly("task");
        assertThat(Files.readString(root.resolve(RuntimeLayout.ARGUMENTS)))
                .contains("-Dloader.path=baobab-apps/baobab-task/lib/baobab-task-0.1.0.jar,baobab-apps/baobab-task/lib/extra-lib-1.0.jar");
        assertThatThrownBy(() -> server.requireDevelopment("up")).isInstanceOf(BaobabValidationException.class).hasMessageContaining("app install");
    }

    @Test
    void refusesAZipThatIsNotABuiltApp() throws IOException {
        Workspace server = Workspace.lookup(serverFolder(temporary.resolve("server"), "0.3.0"));
        Path zip = temporary.resolve("source.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("baobab-task/src/main/resources/baobab-app.json"));
            out.write(RuntimeLayoutTest.MANIFEST.getBytes());
        }
        assertThatThrownBy(() -> AppPackage.install(server, zip, false)).hasMessageContaining("baobab app build");
        assertThat(server.root().resolve("baobab-apps/baobab-task")).doesNotExist();
    }

    @Test
    void upgradeCarriesTheDataAppsAndSettingsAcrossAndKeepsTheOldFolder() throws Exception {
        Path root = serverFolder(temporary.resolve("server"), "0.3.0");
        Workspace server = Workspace.lookup(root);
        AppPackage.install(server, appPackage("0.3.0"), false);
        try (Connection connection = DriverManager.getConnection("jdbc:h2:file:" + root.resolve(".baobab/local-db/baobab") + ";MODE=PostgreSQL", "sa", "")) {
            connection.createStatement().execute("CREATE TABLE kept (id INT)");
        } catch (SQLException error) {
            throw new IllegalStateException(error);
        }
        Files.createDirectories(root.resolve(".baobab/files"));
        Files.writeString(root.resolve(".baobab/files/upload.txt"), "uploaded");
        Files.writeString(root.resolve("config/baobab.properties"), Files.readString(root.resolve("config/baobab.properties")) + "# mine\n");

        Path newer = runtimeZip("0.4.0");
        assertThat(UpgradeCommand.upgrade(server, newer, true)).isZero();

        assertThat(RuntimeLayout.version(root.resolve("baobab-server/server.jar"))).isEqualTo("0.4.0");
        assertThat(root.resolve(".baobab/files/upload.txt")).hasContent("uploaded");
        assertThat(root.resolve(".baobab/local-db")).isDirectory();
        assertThat(root.resolve("config/baobab.properties")).content().contains("# mine");
        assertThat(root.resolve("config/baobab.properties.new")).exists();
        assertThat(Files.readString(root.resolve(RuntimeLayout.ARGUMENTS))).contains("baobab-apps/baobab-task/lib/baobab-task-0.1.0.jar");
        Path kept = temporary.resolve("server-0.3.0");
        assertThat(RuntimeLayout.version(kept.resolve("baobab-server/server.jar"))).isEqualTo("0.3.0");
        try (Stream<Path> backups = Files.list(root.resolve(".baobab/backups"))) {
            assertThat(backups.filter(folder -> Files.isRegularFile(folder.resolve(Backups.MANIFEST))).count()).isEqualTo(1);
        }

        // Going back is a restore of the backup in the kept folder, not an upgrade.
        Path older = runtimeZip("0.2.0");
        assertThatThrownBy(() -> UpgradeCommand.upgrade(Workspace.lookup(root), older, true)).hasMessageContaining("older");
        assertThat(RuntimeLayout.version(root.resolve("baobab-server/server.jar"))).isEqualTo("0.4.0");
    }

    /** A runtime download of {@code version}: a top folder holding a server folder without apps. */
    private Path runtimeZip(String version) throws IOException {
        Path folder = serverFolder(temporary.resolve("build-" + version + "/baobab-runtime-" + version), version);
        Path zip = temporary.resolve("baobab-runtime-" + version + ".zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip)); Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new ZipEntry(folder.getParent().relativize(file).toString().replace('\\', '/')));
                Files.copy(file, out);
            }
        }
        return zip;
    }
}
