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

/** A Baobab clone: the framework source, its apps and the {@code .baobab} folder with local data. */
public record Workspace(Path root) {

    /** The nearest clone at or above {@code start}. */
    public static Workspace find(Path start) {
        for (Path dir = start.toAbsolutePath().normalize(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve("pom.xml")) && Files.isDirectory(dir.resolve("baobab-core"))
                    && Files.isDirectory(dir.resolve("baobab-server"))) {
                return new Workspace(dir);
            }
        }
        throw new BaobabConfigurationException("Not inside a Baobab clone. Change to its folder and run the command again.");
    }

    public static Workspace current() {
        return find(Path.of(""));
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
