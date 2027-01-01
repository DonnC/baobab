package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkspaceAndBuildsTest {

    @TempDir
    Path root;

    private Workspace newClone() throws IOException {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        for (String module : List.of("baobab-core", "baobab-server")) {
            Files.createDirectories(root.resolve(module + "/src/main/java"));
            Files.writeString(root.resolve(module + "/src/main/java/A.java"), "class A {}");
        }
        Files.createDirectories(root.resolve(".baobab"));
        return new Workspace(root);
    }

    private void installApp(String id, boolean on) throws IOException {
        Path app = root.resolve("baobab-apps/baobab-" + id);
        Files.createDirectories(app.resolve("src/main/java"));
        Files.writeString(app.resolve("pom.xml"), "<project/>");
        Files.writeString(app.resolve("src/main/java/B.java"), "class B {}");
        Files.writeString(root.resolve(".baobab/installed-apps.json"), """
                {"version": 1, "apps": [{"app_id": "%s", "artifact_id": "baobab-%s", "enabled": %s, "installed": true, "install_order": 10}]}
                """.formatted(id, id, on));
    }

    @Test
    void findsTheCloneFromAFolderInside() throws IOException {
        newClone();
        Path inside = Files.createDirectories(root.resolve("baobab-core/src/main/java"));
        assertThat(Workspace.find(inside).root()).isEqualTo(root);
    }

    @Test
    void saysSoOutsideAClone() {
        assertThatThrownBy(() -> Workspace.find(root)).isInstanceOf(BaobabConfigurationException.class)
                .hasMessageContaining("Not inside a Baobab clone");
    }

    @Test
    void loadsInstalledAppsWhetherOnOrOff() throws IOException {
        Workspace workspace = newClone();
        installApp("task", false);
        // An app turned off still loads, so it can be turned on without a restart.
        assertThat(workspace.loadedApps()).extracting(app -> app.appId()).containsExactly("task");
        installApp("task", true);
        assertThat(workspace.loadedApps()).extracting(app -> app.appId()).containsExactly("task");
    }

    @Test
    void buildsOnlyWhatChangedAndAppsAfterTheFramework() throws IOException {
        Workspace workspace = newClone();
        installApp("task", true);
        Builds builds = new Builds(workspace);
        Files.createDirectories(root.resolve("baobab-server/target"));
        Files.writeString(root.resolve("baobab-server/target/baobab-server-0.1.0.jar"), "jar");
        Files.createDirectories(root.resolve("baobab-apps/baobab-task/target/classes"));
        assertThat(builds.changed(false)).containsExactly(Builds.FRAMEWORK, "app:baobab-task");

        builds.parts(false).forEach((part, sources) -> builds.remember(part, Builds.fingerprint(Builds.snapshot(sources))));
        assertThat(builds.changed(false)).isEmpty();

        Path source = root.resolve("baobab-apps/baobab-task/src/main/java/B.java");
        Files.setLastModifiedTime(source, FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis() + 5000));
        assertThat(builds.changed(false)).containsExactly("app:baobab-task");

        assertThat(builds.withApps(List.of(Builds.DESK, Builds.FRAMEWORK)))
                .containsExactly(Builds.FRAMEWORK, "app:baobab-task", Builds.DESK);
    }

    @Test
    void ignoresBuildOutputAndTests() throws IOException {
        Workspace workspace = newClone();
        Builds builds = new Builds(workspace);
        String before = Builds.fingerprint(Builds.snapshot(builds.parts(false).get(Builds.FRAMEWORK)));
        Files.createDirectories(root.resolve("baobab-core/target/classes"));
        Files.writeString(root.resolve("baobab-core/target/classes/A.class"), "x");
        Files.createDirectories(root.resolve("baobab-core/src/test/java"));
        Files.writeString(root.resolve("baobab-core/src/test/java/ATest.java"), "x");
        assertThat(Builds.fingerprint(Builds.snapshot(builds.parts(false).get(Builds.FRAMEWORK)))).isEqualTo(before);
    }

    @Test
    void aFileTheServerWroteItselfCausesNoRebuild() throws Exception {
        Workspace workspace = newClone();
        installApp("task", true);
        Builds builds = new Builds(workspace);
        Map<String, Map<Path, Long>> before = Watcher.look(builds, false);
        Path layout = root.resolve("baobab-apps/baobab-task/src/main/java/B.java");
        Files.writeString(layout, "class B { int saved; }");
        Files.setLastModifiedTime(layout, FileTime.fromMillis(System.currentTimeMillis() + 5000));
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(layout)));
        Files.createDirectories(root.resolve(".baobab/dev"));
        Files.writeString(root.resolve(".baobab/dev/server-writes.log"), hash + "\t" + layout + "\n");
        assertThat(Watcher.changed(workspace, before, Watcher.look(builds, false))).isEmpty();

        Files.writeString(layout, "class B { int edited; }");
        Files.setLastModifiedTime(layout, FileTime.fromMillis(System.currentTimeMillis() + 9000));
        assertThat(Watcher.changed(workspace, before, Watcher.look(builds, false))).containsExactly("app:baobab-task");
    }

    @Test
    void readsLibraryCoordinatesFromJarNames() {
        assertThat(AppLibraries.coordinates("gson-2.13.1.jar")).containsExactly("gson", "2.13.1");
        assertThat(AppLibraries.coordinates("jackson-databind-3.3.1.jar")).containsExactly("jackson-databind", "3.3.1");
        assertThat(AppLibraries.coordinates("netty-codec-4.2.7.Final.jar")).containsExactly("netty-codec", "4.2.7.Final");
        assertThat(AppLibraries.coordinates("guava-33.5.0-jre.jar")).containsExactly("guava", "33.5.0-jre");
        assertThat(AppLibraries.coordinates("local.jar")).containsExactly("local", "");
    }

    @Test
    void acceptsTheSupportedNodeVersions() {
        assertThat(List.of("v22.22.3", "v24.15.0", "v26.13.0", "v27.0.0")).allMatch(DoctorCommand::nodeSupported);
        assertThat(List.of("v22.22.2", "v24.14.9", "v25.1.0", "v20.19.0", "garbage")).noneMatch(DoctorCommand::nodeSupported);
    }

    @Test
    void refusesAProcessItDidNotStart() throws IOException {
        Workspace workspace = newClone();
        Files.createDirectories(root.resolve(".baobab/state"));
        long self = ProcessHandle.current().pid();
        Files.writeString(root.resolve(".baobab/state/engine.json"), "{\"pid\": " + self + ", \"started\": \"2000-01-01T00:00:00Z\"}");
        assertThatThrownBy(() -> LocalServer.backend(workspace).running()).hasMessageContaining("is no longer the Baobab server");

        Files.writeString(root.resolve(".baobab/state/engine.json"), "{\"pid\": " + Long.MAX_VALUE / 2 + "}");
        assertThat(LocalServer.backend(workspace).running()).isEmpty();
        assertThat(root.resolve(".baobab/state/engine.json")).doesNotExist();
    }

    @Test
    void aChangedAppRebuildsTheAppsThatDependOnItAfterIt() throws IOException {
        Workspace workspace = newClone();
        StringBuilder entries = new StringBuilder();
        String[][] apps = {{"payouts", "\"baobab-core\", \"customer >=0.1.0\""}, {"customer", "\"baobab-core\""}, {"other", "\"baobab-core\""}};
        int order = 10;
        for (String[] app : apps) {
            Path module = root.resolve("baobab-apps/baobab-" + app[0]);
            Files.createDirectories(module.resolve("src/main/resources"));
            Files.writeString(module.resolve("pom.xml"), "<project/>");
            Files.writeString(module.resolve("src/main/resources/baobab-app.json"), """
                    {"app_id": "%s", "artifact_id": "baobab-%s", "app_name": "%s", "app_label": "%s", "package_name": "com.example.%s",
                     "version": "0.1.0", "manifest_version": "1", "author": "Test", "description": "Test app", "dependencies": [%s]}
                    """.formatted(app[0], app[0], app[0], app[0], app[0], app[1]));
            if (entries.length() > 0) entries.append(",");
            entries.append("""
                    {"app_id": "%s", "artifact_id": "baobab-%s", "enabled": true, "installed": true, "install_order": %d}""".formatted(app[0], app[0], order += 10));
        }
        Files.writeString(root.resolve(".baobab/installed-apps.json"), "{\"version\": 1, \"apps\": [" + entries + "]}");
        Builds builds = new Builds(workspace);
        // Payouts loads first but needs Customer, so it is rebuilt after it; Other is untouched.
        assertThat(builds.withApps(List.of("app:baobab-customer"))).containsExactly("app:baobab-customer", "app:baobab-payouts");
        assertThat(builds.withApps(List.of("app:baobab-payouts"))).containsExactly("app:baobab-payouts");
    }

    @Test
    void aChangedPortalIsBuiltBeforeItsAppWhichIsRebuiltToPackageIt() throws IOException {
        Workspace workspace = newClone();
        installApp("shop", true);
        Path app = root.resolve("baobab-apps/baobab-shop");
        Files.createDirectories(app.resolve("portals/customer/src"));
        Files.writeString(app.resolve("portals/customer/angular.json"), "{}");
        Files.createDirectories(app.resolve("src/main/resources/baobab"));
        Files.writeString(app.resolve("src/main/resources/baobab/portals.json"), """
                {"version": 1, "portals": [{"id": "customer", "prefix": "/customer", "source": "portals/customer", "metadata": {}}]}
                """);
        Builds builds = new Builds(workspace);

        assertThat(builds.parts(false)).containsKeys("portal:baobab-shop/customer", "app:baobab-shop");
        assertThat(builds.withApps(List.of("portal:baobab-shop/customer"))).containsExactly("portal:baobab-shop/customer", "app:baobab-shop");
        assertThat(builds.withApps(List.of("framework"))).containsExactly("framework", "app:baobab-shop");
    }

    @Test
    void aPortalBuildIsStagedWithoutSourceMapsAndWithoutOlderFiles() throws IOException {
        Path app = Files.createDirectories(root.resolve("app"));
        Portals.Portal portal = new Portals.Portal(app, "customer", "/customer", app.resolve("portals/customer"));
        Path build = Files.createDirectories(root.resolve("build/browser"));
        Files.writeString(build.resolve("index.html"), "<html><head><base href=\"/customer/\"></head></html>");
        Files.writeString(build.resolve("main-1.js"), "1");
        Files.createDirectories(portal.staged());
        Files.writeString(portal.staged().resolve("main-0.js"), "old");

        Portals.stage(portal, build);
        assertThat(portal.staged().resolve("main-1.js")).exists();
        assertThat(portal.staged().resolve("main-0.js")).doesNotExist();

        Files.writeString(build.resolve("main-1.js.map"), "{}");
        assertThatThrownBy(() -> Portals.stage(portal, build)).hasMessageContaining("source maps");
        Files.delete(build.resolve("main-1.js.map"));
        Files.writeString(build.resolve("index.html"), "<base href=\"/other/\">");
        assertThatThrownBy(() -> Portals.stage(portal, build)).hasMessageContaining("not built for /customer/");
    }
}
