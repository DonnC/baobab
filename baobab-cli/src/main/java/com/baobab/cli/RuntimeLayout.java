package com.baobab.cli;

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
    private static final List<String> FILES = List.of("bin/baobab-server", "bin/baobab-server.cmd", "config/baobab.properties");

    private RuntimeLayout() {
    }

    static void write(Workspace workspace, Path target) {
        Path serverJar = workspace.serverJar();
        Path desk = workspace.dataDir().resolve("desk");
        if (serverJar == null || !Files.isDirectory(desk.resolve("browser"))) {
            throw new BaobabConfigurationException("Build first: baobab build.");
        }
        Path root = target.toAbsolutePath().normalize();
        try {
            Files.createDirectories(root.resolve("baobab-server"));
            Files.copy(serverJar, root.resolve("baobab-server/server.jar"), StandardCopyOption.REPLACE_EXISTING);
            copyTree(desk, root.resolve("desk"));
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
