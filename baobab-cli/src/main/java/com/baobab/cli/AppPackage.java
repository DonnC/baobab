package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppDependencies;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.baobab.core.utils.BaobabJsonUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A built app package: one zip with a folder named after the app, holding its built resources (metadata, changelogs,
 * built portals) and a {@code lib} folder with its jar and the libraries it brings beyond the framework. Its manifest
 * records the Baobab version it was built with. A server installs it with {@code baobab app install}.
 */
final class AppPackage {

    private AppPackage() {
    }

    /** Builds the app and its portals where they changed, then writes the package into the app's target folder. */
    static Path build(Workspace workspace, String name) {
        workspace.requireDevelopment("app build");
        Map.Entry<Path, BaobabAppManifest> app = Apps.find(workspace, name);
        String artifact = app.getValue().artifactId();
        if (workspace.loadedApps().stream().noneMatch(entry -> entry.artifactId().equals(artifact))) {
            throw new BaobabValidationException(app.getValue().appLabel() + " is not installed here. Install it first: baobab app install " + app.getValue().appId());
        }
        Builds builds = new Builds(workspace);
        List<String> changed = builds.changed(false);
        if (!changed.isEmpty()) builds.build(changed);
        Path serverJar = workspace.serverJar();
        if (serverJar == null) throw new BaobabConfigurationException("The server is not built. Run baobab build.");
        Path staging = workspace.dataDir().resolve("staging/package-" + artifact);
        Path zip = app.getKey().resolve("target").resolve(artifact + "-" + app.getValue().version() + ".zip");
        try {
            if (Files.exists(staging)) AppSources.delete(staging);
            stage(workspace, app.getKey(), staging.resolve(artifact), serverJar);
            zip(staging, zip);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            if (Files.exists(staging)) AppSources.delete(staging);
        }
        return zip;
    }

    /**
     * Copies a built app as a server loads it: its resources, its jar, and its libraries beyond the framework's, with
     * the Baobab version it was built with in its manifest.
     */
    static void stage(Workspace workspace, Path module, Path target, Path serverJar) throws IOException {
        BaobabAppManifest app = Apps.read(module);
        RuntimeLayout.copyTree(module.resolve("target/classes"), target);
        Path lib = Files.createDirectories(target.resolve("lib"));
        Path jar = RuntimeLayout.builtJar(module);
        Files.copy(jar, lib.resolve(jar.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        Set<String> apps = Apps.present(workspace).values().stream().map(BaobabAppManifest::artifactId).collect(Collectors.toSet());
        for (Path library : AppLibraries.beyondFramework(app.appId(), module, AppLibraries.frameworkLibraries(serverJar), apps, true)) {
            Files.copy(library, lib.resolve(library.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        }
        stamp(target.resolve("baobab-app.json"), workspace.frameworkVersion());
    }

    /** Records in the package's manifest which Baobab version it was built with. */
    private static void stamp(Path manifest, String version) throws IOException {
        Map<String, Object> fields = new LinkedHashMap<>(BaobabJsonUtils.toMap(Files.readString(manifest)));
        fields.put("baobab_version", version);
        Files.writeString(manifest, BaobabJsonUtils.toPrettyJson(fields) + "\n");
    }

    private static void zip(Path staging, Path zip) throws IOException {
        Files.createDirectories(zip.getParent());
        Path partial = zip.resolveSibling(zip.getFileName() + ".part");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(partial)); Stream<Path> files = Files.walk(staging)) {
            for (Path file : files.sorted().toList()) {
                if (file.equals(staging)) continue;
                String name = staging.relativize(file).toString().replace('\\', '/') + (Files.isDirectory(file) ? "/" : "");
                out.putNextEntry(new ZipEntry(name));
                if (Files.isRegularFile(file)) Files.copy(file, out);
                out.closeEntry();
            }
        }
        Files.move(partial, zip, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Installs a built app package in a server folder, with the server stopped, replacing an earlier version of the
     * same app. The Baobab version it was built with is shown, never refused. The server loads it at its next start.
     */
    static BaobabAppManifest install(Workspace server, Path zip, Boolean sampleData) {
        if (!Files.isRegularFile(zip) || !zip.getFileName().toString().endsWith(".zip")) {
            throw new BaobabValidationException("On a server, install an app package made with baobab app build: a .zip file.");
        }
        if (LocalServer.serving(server)) {
            throw new BaobabValidationException("Stop the server before installing, so it loads the app cleanly at its next start.");
        }
        Path staging = server.dataDir().resolve("staging/install-" + System.currentTimeMillis());
        Path stateFile = server.dataDir().resolve("installed-apps.json");
        try {
            AppSources.extract(zip, staging);
            Path module = single(staging, zip);
            BaobabAppManifest app = Apps.read(module);
            Apps.requireDependencies(Apps.with(Apps.enabled(server), app), "Install the apps it needs first.");
            describeVersion(app, server.frameworkVersion());
            boolean sample = Apps.shipsSampleData(module) && (sampleData != null ? sampleData
                    : Terminal.interactive() && Terminal.confirm("Load " + app.appLabel() + "'s sample records?", false, "--sample-data"));
            Path target = server.apps().resolve(app.artifactId());
            if (Files.exists(target)) requireSameDocumentTypes(target, module);
            Path previous = staging.resolve("previous");
            byte[] state = Files.isRegularFile(stateFile) ? Files.readAllBytes(stateFile) : null;
            Files.createDirectories(server.apps());
            if (Files.exists(target)) Files.move(target, previous);
            Files.move(module, target);
            try {
                Apps.install(server, app, sample);
                RuntimeLayout.writeArguments(server);
            } catch (RuntimeException failed) {
                AppSources.delete(target);
                if (Files.exists(previous)) Files.move(previous, target);
                if (state != null) Files.write(stateFile, state);
                else Files.deleteIfExists(stateFile);
                RuntimeLayout.writeArguments(server);
                throw failed;
            }
            return app;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            if (Files.exists(staging)) AppSources.delete(staging);
        }
    }

    /**
     * An update keeps every document type the installed version has: a type that is gone was renamed or dropped, and
     * its records would be left without a form. The update is refused before anything changes.
     */
    static void requireSameDocumentTypes(Path installed, Path update) {
        Set<String> missing = new TreeSet<>(Apps.documentTypes(installed));
        missing.removeAll(Apps.documentTypes(update));
        if (!missing.isEmpty()) {
            throw new BaobabValidationException("Update refused: " + String.join(", ", missing)
                    + (missing.size() == 1 ? " is" : " are") + " missing from this version. A document type cannot be renamed.");
        }
    }

    /** The one app folder in an unpacked package. */
    private static Path single(Path staging, Path zip) throws IOException {
        try (Stream<Path> folders = Files.list(staging)) {
            List<Path> apps = folders.filter(folder -> Files.isRegularFile(folder.resolve("baobab-app.json")) && Files.isDirectory(folder.resolve("lib"))).toList();
            if (apps.size() != 1) {
                throw new BaobabValidationException(zip + " is not an app package. Make one with baobab app build APP, in the app's clone or project.");
            }
            return apps.getFirst();
        }
    }

    /** Says how the Baobab version the app was built with compares with the server's. */
    static void describeVersion(BaobabAppManifest app, String serverVersion) {
        String built = app.baobabVersion();
        if (built == null) {
            Terminal.say(app.appLabel() + " does not record the Baobab version it was built with; this server runs " + serverVersion + ".");
            return;
        }
        int order = BaobabAppDependencies.compareVersions(built, serverVersion);
        if (order > 0) {
            Terminal.warn(app.appLabel() + " was built with Baobab " + built + ", newer than this server's " + serverVersion
                    + ". What it uses from " + built + " may not work until the server is upgraded: baobab upgrade.");
        } else if (order < 0) {
            Terminal.say(app.appLabel() + " was built with Baobab " + built + "; this server runs " + serverVersion
                    + ". Check its screens and jobs after the start.");
        }
    }

    /** The apps of a server folder whose recorded Baobab version differs from {@code version}, for upgrades. */
    static void describeVersions(Workspace server, String version) {
        for (InstalledAppEntry entry : server.loadedApps()) {
            Path module = server.apps().resolve(entry.artifactId());
            if (Files.isRegularFile(Apps.manifestPath(module))) describeVersion(Apps.read(module), version);
        }
    }
}
