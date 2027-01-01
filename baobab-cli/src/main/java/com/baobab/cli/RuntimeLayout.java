package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;

import com.baobab.core.module.InstalledAppsState;
import com.baobab.core.utils.BaobabJsonUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A runnable server laid out from a built workspace, without sources: the server jar, the built Desk, each installed
 * app's resources and jar, the libraries the apps bring beyond the framework's own, the live settings, and the scripts
 * and arguments that start it. Paths are relative to the folder, so it can be moved, zipped or copied to Windows.
 * The runtime download and the Docker image are built this way.
 */
final class RuntimeLayout {

    /** Shipped beside the server, from this command's resources/runtime. */
    private static final List<String> FILES = List.of("bin/baobab", "bin/baobab.cmd", "bin/baobab-server", "bin/baobab-server.cmd",
            "config/baobab.properties");
    /** The Java arguments the start scripts pass, relative to the folder. */
    static final String ARGUMENTS = "runtime/launch.args";
    /** The Maven wrapper a project's apps are built with. */
    static final List<String> MAVEN_WRAPPER = List.of("mvnw", "mvnw.cmd", ".mvn/wrapper/maven-wrapper.properties");

    private RuntimeLayout() {
    }

    static void write(Workspace workspace, Path target) {
        Path serverJar = workspace.serverJar();
        Path desk = workspace.deskBrowser().getParent();
        if (serverJar == null || !Files.isDirectory(desk.resolve("browser"))) {
            throw new BaobabConfigurationException("Build first: baobab build.");
        }
        Path root = target.toAbsolutePath().normalize();
        try {
            Files.createDirectories(root.resolve("baobab-server"));
            Files.copy(serverJar, root.resolve("baobab-server/server.jar"), StandardCopyOption.REPLACE_EXISTING);
            copyTree(desk, root.resolve("desk"));
            developerTools(workspace, root);
            Files.createDirectories(root.resolve("baobab-apps"));
            List<InstalledAppEntry> apps = workspace.loadedApps();
            for (InstalledAppEntry app : apps) {
                AppPackage.stage(workspace, workspace.apps().resolve(app.artifactId()), root.resolve("baobab-apps").resolve(app.artifactId()), serverJar);
            }
            if (!apps.isEmpty()) {
                Files.createDirectories(root.resolve(".baobab"));
                Files.writeString(root.resolve(".baobab/installed-apps.json"),
                        BaobabJsonUtils.toPrettyJson(new InstalledAppsState(1, apps)) + "\n");
            }
            writeArguments(new Workspace(root, root));
            for (String file : FILES) {
                Path copy = root.resolve(file);
                Files.createDirectories(copy.getParent());
                try (var in = RuntimeLayout.class.getResourceAsStream("/runtime/" + file)) {
                    if (in == null) throw new BaobabConfigurationException("This baobab command is missing runtime/" + file + ". Rebuild it.");
                    Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING);
                }
                if (!file.endsWith(".cmd") && file.startsWith("bin/")) copy.toFile().setExecutable(true, false);
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /**
     * Writes the arguments that start a server folder's server with its installed apps: each app's own jar and the
     * libraries the apps bring beyond the framework. Paths are relative to the folder, which the scripts make the
     * working directory. Run again after an app is installed or removed.
     */
    static void writeArguments(Workspace server) {
        Path root = server.root();
        Path serverJar = root.resolve("baobab-server/server.jar");
        List<Path> loaded = new ArrayList<>();
        for (InstalledAppEntry app : server.loadedApps()) {
            loaded.add(appJar(root.resolve("baobab-apps").resolve(app.artifactId()).resolve("lib"), app.artifactId()));
        }
        loaded.addAll(AppLibraries.libraries(server, serverJar).values());
        List<String> arguments = new ArrayList<>();
        arguments.add("-Dbaobab.bootstrap.workspaceRoot=.");
        if (loaded.isEmpty()) {
            arguments.addAll(List.of("-jar", "baobab-server/server.jar"));
        } else {
            List<String> paths = loaded.stream().map(jar -> root.relativize(jar.toAbsolutePath().normalize()).toString().replace('\\', '/')).toList();
            if (paths.stream().anyMatch(path -> path.contains(",") || path.contains(" "))) {
                throw new BaobabConfigurationException("An app jar's name contains a comma or a space, which the server cannot load.");
            }
            arguments.addAll(List.of("-Dloader.path=" + String.join(",", paths), "-cp", "baobab-server/server.jar",
                    "org.springframework.boot.loader.launch.PropertiesLauncher"));
        }
        arguments.add("--baobab.runtime.desk-path=desk/browser");
        try {
            Files.createDirectories(root.resolve("runtime"));
            Files.write(root.resolve(ARGUMENTS), arguments);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** The Baobab version of a server jar: the version of the baobab-core it holds. */
    static String version(Path serverJar) {
        if (serverJar == null) throw new BaobabConfigurationException("This folder has no Baobab server.");
        try (ZipFile jar = new ZipFile(serverJar.toFile())) {
            return jar.stream().map(ZipEntry::getName)
                    .filter(name -> name.matches("BOOT-INF/lib/baobab-core-.+\\.jar"))
                    .map(name -> name.substring("BOOT-INF/lib/baobab-core-".length(), name.length() - ".jar".length()))
                    .findFirst().orElseThrow(() -> new BaobabConfigurationException(serverJar + " is not a Baobab server."));
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot read " + serverJar + ": " + error.getMessage(), error);
        }
    }

    /** An app's own jar in its lib folder. */
    static Path appJar(Path lib, String artifactId) {
        try (Stream<Path> files = Files.list(lib)) {
            return files.filter(file -> AppLibraries.coordinates(file.getFileName().toString())[0].equals(artifactId)).findFirst()
                    .orElseThrow(() -> new BaobabConfigurationException("App " + artifactId + " has no " + artifactId + " jar in " + lib + "."));
        } catch (IOException error) {
            throw new BaobabConfigurationException("App " + artifactId + " has no lib folder: " + lib, error);
        }
    }

    /**
     * What developing apps against this runtime needs, beside the server: the baobab command, the Maven wrapper that
     * builds apps, and the two packages portals use, with the Angular components compiled.
     */
    private static void developerTools(Workspace workspace, Path root) throws IOException {
        if (workspace.isProject()) {
            for (String folder : List.of("cli", "maven", "packages")) copyTree(workspace.runtime().resolve(folder), root.resolve(folder));
            return;
        }
        Path cli = ownJar();
        if (cli != null) {
            Files.createDirectories(root.resolve("cli/lib"));
            Files.copy(cli, root.resolve("cli/baobab-cli.jar"), StandardCopyOption.REPLACE_EXISTING);
            // The libraries its manifest names, from beside it.
            try (JarFile jar = new JarFile(cli.toFile())) {
                String classPath = jar.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
                for (String library : classPath == null ? new String[0] : classPath.trim().split("\\s+")) {
                    Files.copy(cli.resolveSibling(library), root.resolve("cli").resolve(library), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        for (String file : MAVEN_WRAPPER) {
            Path source = workspace.root().resolve(file);
            if (!Files.isRegularFile(source)) continue;
            Path copy = root.resolve("maven").resolve(file);
            Files.createDirectories(copy.getParent());
            Files.copy(source, copy, StandardCopyOption.REPLACE_EXISTING);
        }
        Path web = workspace.webPackage();
        if (Files.isDirectory(web)) {
            copyTree(web, root.resolve("packages/web"));
            Files.deleteIfExists(root.resolve("packages/web/index.test.cjs"));
        }
        Path components = workspace.uiAngularPackage();
        if (Files.isDirectory(components.resolve("src"))) {
            int exit = Portals.buildUiComponents(workspace, Shell.require("node", "Install Node.js to build the Angular components."),
                    workspace.log("build.out.log"));
            if (exit != 0) throw new BaobabConfigurationException("The Angular components did not build. See " + workspace.log("build.out.log"));
            Path target = root.resolve("packages/ui-angular");
            copyTree(components.resolve("dist"), target.resolve("dist"));
            for (String file : List.of("package.json", "README.md")) Files.copy(components.resolve(file), target.resolve(file), StandardCopyOption.REPLACE_EXISTING);
        }
        // The Angular CLI that makes a project's portals: the one Desk is built with.
        Path angular = workspace.root().resolve("desk/node_modules/@angular/cli/package.json");
        if (Files.isRegularFile(angular)) {
            Object version = BaobabJsonUtils.toMap(Files.readString(angular)).get("version");
            Files.createDirectories(root.resolve("packages"));
            Files.writeString(root.resolve("packages/angular-cli.version"), version + "\n");
        }
    }

    /** This command's jar, or null when it runs from compiled classes, as in its own tests. */
    private static Path ownJar() {
        try {
            Path location = Path.of(RuntimeLayout.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return Files.isRegularFile(location) ? location : null;
        } catch (URISyntaxException | RuntimeException unknown) {
            return null;
        }
    }

    static Path builtJar(Path module) throws IOException {
        try (Stream<Path> files = Files.list(module.resolve("target"))) {
            return files.filter(file -> {
                String name = file.getFileName().toString();
                return name.endsWith(".jar") && !name.endsWith("-sources.jar") && !name.endsWith("-plain.jar");
            }).findFirst().orElseThrow(() -> new BaobabConfigurationException("App " + module.getFileName() + " has no built jar. Build first: baobab build."));
        }
    }

    static void copyTree(Path source, Path target) throws IOException {
        if (!Files.isDirectory(source)) return;
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.sorted(Comparator.naturalOrder()).toList()) {
                Path copy = target.resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) Files.createDirectories(copy);
                else Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
}
