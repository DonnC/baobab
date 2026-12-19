package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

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
            List<Path> loaded = new ArrayList<>();
            for (InstalledAppEntry app : workspace.loadedApps()) {
                Path module = workspace.apps().resolve(app.artifactId());
                Path appRoot = root.resolve("baobab-apps").resolve(app.artifactId());
                // The server reads an app's metadata, changelogs and portals as files, and loads its code from its jar.
                copyTree(module.resolve("target/classes"), appRoot);
                Path jar = appJar(module);
                Path appJar = appRoot.resolve("lib").resolve(jar.getFileName());
                Files.createDirectories(appJar.getParent());
                Files.copy(jar, appJar, StandardCopyOption.REPLACE_EXISTING);
                loaded.add(appJar);
            }
            Path libs = root.resolve("lib");
            for (Path library : AppLibraries.libraries(workspace, serverJar).values()) {
                Files.createDirectories(libs);
                Path copy = libs.resolve(library.getFileName());
                Files.copy(library, copy, StandardCopyOption.REPLACE_EXISTING);
                loaded.add(copy);
            }
            // Relative to the folder, which the start scripts make the working directory.
            List<String> arguments = new ArrayList<>();
            arguments.add("-Dbaobab.bootstrap.workspaceRoot=.");
            if (loaded.isEmpty()) {
                arguments.addAll(List.of("-jar", "baobab-server/server.jar"));
            } else {
                List<String> paths = loaded.stream().map(jar -> root.relativize(jar).toString().replace('\\', '/')).toList();
                if (paths.stream().anyMatch(path -> path.contains(",") || path.contains(" "))) {
                    throw new BaobabConfigurationException("An app jar's name contains a comma or a space, which the server cannot load.");
                }
                arguments.addAll(List.of("-Dloader.path=" + String.join(",", paths), "-cp", "baobab-server/server.jar",
                        "org.springframework.boot.loader.launch.PropertiesLauncher"));
            }
            arguments.add("--baobab.runtime.desk-path=desk/browser");
            Files.createDirectories(root.resolve("runtime"));
            Files.write(root.resolve("runtime/launch.args"), arguments);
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
            try (java.util.jar.JarFile jar = new java.util.jar.JarFile(cli.toFile())) {
                String classPath = jar.getManifest().getMainAttributes().getValue(java.util.jar.Attributes.Name.CLASS_PATH);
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
            Object version = com.baobab.core.utils.BaobabJsonUtils.toMap(Files.readString(angular)).get("version");
            Files.createDirectories(root.resolve("packages"));
            Files.writeString(root.resolve("packages/angular-cli.version"), version + "\n");
        }
    }

    /** This command's jar, or null when it runs from compiled classes, as in its own tests. */
    private static Path ownJar() {
        try {
            Path location = Path.of(RuntimeLayout.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return Files.isRegularFile(location) ? location : null;
        } catch (java.net.URISyntaxException | RuntimeException unknown) {
            return null;
        }
    }

    private static Path appJar(Path module) throws IOException {
        try (Stream<Path> files = Files.list(module.resolve("target"))) {
            return files.filter(file -> {
                String name = file.getFileName().toString();
                return name.endsWith(".jar") && !name.endsWith("-sources.jar") && !name.endsWith("-plain.jar");
            }).findFirst().orElseThrow(() -> new BaobabConfigurationException("App " + module.getFileName() + " has no built jar. Build first: baobab build."));
        }
    }

    private static void copyTree(Path source, Path target) throws IOException {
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
