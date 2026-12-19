package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.module.InstalledAppsState;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.baobab.core.utils.BaobabJsonUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;

/**
 * Where the command works: a Baobab clone, with the framework's source, or a project, whose {@code baobab.json} pins a
 * Baobab version and whose server, Desk and shared web packages come from that version's runtime. Both keep their apps
 * in {@code baobab-apps} and local data in {@code .baobab}.
 */
public record Workspace(Path root, Path runtime) {

    /** A clone. */
    public Workspace(Path root) {
        this(root, null);
    }

    /** The nearest clone or project at or above {@code start}. */
    public static Workspace find(Path start) {
        Workspace found = lookup(start);
        if (found == null) {
            throw new BaobabConfigurationException("Not inside a Baobab clone or project. Change to one, or run baobab up, "
                    + "baobab app create or baobab app install in an empty folder to make it a project.");
        }
        return found;
    }

    /** The nearest clone or project at or above {@code start}, or null. */
    static Workspace lookup(Path start) {
        for (Path dir = start.toAbsolutePath().normalize(); dir != null; dir = dir.getParent()) {
            if (isClone(dir)) return new Workspace(dir);
            if (Files.isRegularFile(dir.resolve(Project.FILE))) return new Workspace(dir, Project.runtimeFor(dir));
        }
        return null;
    }

    static boolean isClone(Path dir) {
        return Files.isRegularFile(dir.resolve("pom.xml")) && Files.isDirectory(dir.resolve("baobab-core"))
                && Files.isDirectory(dir.resolve("baobab-server"));
    }

    public static Workspace current() {
        return find(Path.of(""));
    }

    /** A project: the framework comes from a runtime, not from source. */
    public boolean isProject() {
        return runtime != null;
    }

    /** The built Desk the server serves. */
    public Path deskBrowser() {
        return isProject() ? runtime.resolve("desk/browser") : root.resolve(Builds.deskOutput()).resolve("browser");
    }

    /** The framework's {@code @baobab/web} package, which portals link. */
    public Path webPackage() {
        return isProject() ? Project.packages(this).resolve("web") : root.resolve("sdk/typescript/web");
    }

    /** The framework's {@code @baobab/ui-angular} package, which Angular portals link. */
    public Path uiAngularPackage() {
        return isProject() ? Project.packages(this).resolve("ui-angular") : root.resolve(Portals.UI_COMPONENTS);
    }

    public Path apps() {
        return root.resolve("baobab-apps");
    }

    public Path dataDir() {
        return root.resolve(".baobab");
    }

    public Path state(String name) {
        return dataDir().resolve("state").resolve(name);
    }

    public Path log(String name) {
        return dataDir().resolve("logs").resolve(name);
    }

    public Path mavenWrapper() {
        return root.resolve(isWindows() ? "mvnw.cmd" : "mvnw");
    }

    public Path serverJar() {
        if (isProject()) {
            Path jar = runtime.resolve("baobab-server/server.jar");
            return Files.isRegularFile(jar) ? jar : null;
        }
        try (var jars = Files.list(root.resolve("baobab-server/target"))) {
            return jars.filter(jar -> jar.getFileName().toString().matches("baobab-server-.*\\.jar"))
                    .filter(jar -> !jar.getFileName().toString().endsWith("-plain.jar"))
                    .findFirst().orElse(null);
        } catch (IOException missing) {
            return null;
        }
    }

    /** Apps that are installed and on, in install order. */
    public List<InstalledAppEntry> loadedApps() {
        Path file = dataDir().resolve("installed-apps.json");
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try {
            InstalledAppsState state = BaobabJsonUtils.fromJson(Files.readString(file), InstalledAppsState.class);
            return state.apps().stream().filter(app -> app.installed() && app.enabled())
                    .sorted(Comparator.comparingInt(InstalledAppEntry::installOrder)).toList();
        } catch (IOException | RuntimeException unreadable) {
            throw new BaobabConfigurationException("Cannot read " + file + ": " + unreadable.getMessage(), unreadable);
        }
    }

    /** Runs {@code work} while no other baobab command changes this workspace. */
    public <T> T exclusively(java.util.function.Supplier<T> work) {
        Path lock = state("local-operation.lock");
        try {
            Files.createDirectories(lock.getParent());
            try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock held = channel.tryLock()) {
                if (held == null) {
                    throw new BaobabConfigurationException("Another baobab command is changing this workspace. Wait for it to finish.");
                }
                return work.get();
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().startsWith("windows");
    }
}
