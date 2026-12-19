package com.baobab.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuntimeLayoutTest {

    @TempDir
    Path root;

    @Test
    void layoutHoldsTheAppsAndOnlyTheLibrariesTheFrameworkLacks() throws IOException {
        Workspace workspace = builtWorkspace();
        Path target = root.resolve("out");

        RuntimeLayout.write(workspace, target);

        assertThat(target.resolve("baobab-server/server.jar")).isRegularFile();
        assertThat(target.resolve("desk/browser/index.html")).isRegularFile();
        assertThat(target.resolve("baobab-apps/baobab-task/baobab-app.json")).isRegularFile();
        assertThat(target.resolve("baobab-apps/baobab-task/lib/baobab-task-0.1.0.jar")).isRegularFile();
        // The framework already has baobab-core; a second copy would define every core document twice.
        assertThat(target.resolve("baobab-apps/baobab-task/lib/baobab-core-0.1.0.jar")).doesNotExist();
        assertThat(target.resolve("baobab-apps/baobab-task/lib/extra-lib-1.0.jar")).isRegularFile();
        // The app records the Baobab version it was built with, and the folder which apps it runs.
        assertThat(Files.readString(target.resolve("baobab-apps/baobab-task/baobab-app.json"))).contains("\"baobab_version\" : \"0.1.0\"");
        assertThat(Files.readString(target.resolve(".baobab/installed-apps.json"))).contains("baobab-task");
        assertThat(Workspace.isServerFolder(target)).isTrue();
        assertThat(new Workspace(target, target).frameworkVersion()).isEqualTo("0.1.0");
        String arguments = Files.readString(target.resolve("runtime/launch.args"));
        // Relative paths, so the folder can be zipped and unpacked anywhere, Windows included.
        assertThat(arguments).contains("-Dbaobab.bootstrap.workspaceRoot=.")
                .contains("-Dloader.path=baobab-apps/baobab-task/lib/baobab-task-0.1.0.jar,baobab-apps/baobab-task/lib/extra-lib-1.0.jar")
                .doesNotContain("baobab-core").doesNotContain(root.toString())
                .contains("PropertiesLauncher").contains("--baobab.runtime.desk-path=desk/browser");
        assertThat(target.resolve("bin/baobab-server")).isExecutable();
        assertThat(target.resolve("bin/baobab-server.cmd")).isRegularFile();
        assertThat(Files.readString(target.resolve("config/baobab.properties"))).contains("baobab.runtime.mode=live");
    }

    @Test
    void layoutNeedsABuild() throws IOException {
        Files.createDirectories(root.resolve(".baobab"));
        assertThatThrownBy(() -> RuntimeLayout.write(new Workspace(root), root.resolve("out"))).hasMessageContaining("baobab build");
    }

    private Workspace builtWorkspace() throws IOException {
        Path serverTarget = Files.createDirectories(root.resolve("baobab-server/target"));
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(serverTarget.resolve("baobab-server-0.1.0.jar")))) {
            zip.putNextEntry(new ZipEntry("BOOT-INF/lib/baobab-core-0.1.0.jar"));
            zip.closeEntry();
        }
        Files.createDirectories(root.resolve(".baobab/desk/browser"));
        Files.writeString(root.resolve(".baobab/desk/browser/index.html"), "<html></html>");
        Files.writeString(root.resolve(".baobab/installed-apps.json"), """
                {"version": 1, "apps": [{"app_id": "task", "artifact_id": "baobab-task", "enabled": true, "installed": true, "install_order": 10}]}
                """);
        Path module = root.resolve("baobab-apps/baobab-task/target");
        Files.createDirectories(module.resolve("classes"));
        Files.writeString(module.resolve("classes/baobab-app.json"), MANIFEST);
        Files.createDirectories(root.resolve("baobab-apps/baobab-task/src/main/resources"));
        Files.writeString(root.resolve("baobab-apps/baobab-task/src/main/resources/baobab-app.json"), MANIFEST);
        Files.writeString(root.resolve("pom.xml"), "<project><artifactId>baobab-parent</artifactId><version>0.1.0</version></project>");
        jar(module.resolve("baobab-task-0.1.0.jar"));
        Files.createDirectories(module.resolve("runtime-lib"));
        jar(module.resolve("runtime-lib/baobab-core-0.1.0.jar"));
        jar(module.resolve("runtime-lib/extra-lib-1.0.jar"));
        return new Workspace(root);
    }

    static final String MANIFEST = """
            {"app_id": "task", "app_name": "baobab-task", "app_label": "Task", "package_name": "com.baobab.task",
             "artifact_id": "baobab-task", "version": "0.1.0", "manifest_version": "1", "author": "DonnC Lab",
             "description": "For tests"}
            """;

    private static void jar(Path file) throws IOException {
        try (OutputStream out = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.closeEntry();
        }
    }
}
