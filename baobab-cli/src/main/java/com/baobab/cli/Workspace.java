package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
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
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where the command works: a Baobab clone, with the framework's source; a project, whose {@code baobab.json} pins a
 * Baobab version and whose server, Desk and shared web packages come from that version's runtime; or a server folder,
 * a runtime that a server runs from, where {@code runtime} is the folder itself. All keep their apps in
 * {@code baobab-apps} and their data in {@code .baobab}.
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
            throw new BaobabConfigurationException("Not inside a Baobab clone, project or server folder. Change to one, or run "
                    + "baobab up, baobab app create or baobab app install in an empty folder to make it a project.");
        }
        return found;
    }

    /** The nearest clone or project at or above {@code start}, or null. */
    static Workspace lookup(Path start) {
        for (Path dir = start.toAbsolutePath().normalize(); dir != null; dir = dir.getParent()) {
            if (isClone(dir)) return new Workspace(dir);
            if (Files.isRegularFile(dir.resolve(Project.FILE))) return new Workspace(dir, Project.withWrapper(dir, Project.runtimeFor(dir)));
            if (isServerFolder(dir)) return new Workspace(dir, dir);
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

    /** A folder a server runs from: a runtime download or a runtime laid out with apps. */
    static boolean isServerFolder(Path dir) {
        return Files.isRegularFile(dir.resolve(RuntimeLayout.ARGUMENTS)) && Files.isRegularFile(dir.resolve("baobab-server/server.jar"));
    }

    /** A project: apps are developed against a pinned runtime. */
    public boolean isProject() {
        return runtime != null && !isServer();
    }

    /** A server folder: built apps are installed, nothing is developed. */
    public boolean isServer() {
        return runtime != null && runtime.equals(root);
    }

    /** The framework, Desk and portal packages come built, from a runtime, in a project and on a server. */
    public boolean builtFramework() {
        return runtime != null;
    }

    /** Refuses a command meant for developing apps when run in a server folder. */
    public void requireDevelopment(String command) {
        if (isServer()) {
            throw new BaobabValidationException("`baobab " + command + "` develops apps, in a clone or project. In a server folder: "
                    + "status, logs, app list, app install PACKAGE.zip, app uninstall, backup, restore and upgrade.");
        }
    }

    /** The Baobab version: a project's pin, a server's runtime, or a clone's source. */
    public String frameworkVersion() {
        if (isProject()) return Project.pin(root);
        if (isServer()) return RuntimeLayout.version(serverJar());
        try {
            Matcher matcher = Pattern.compile("<artifactId>baobab-parent</artifactId>\\s*<version>([^<]+)</version>")
                    .matcher(Files.readString(root.resolve("pom.xml")));
            if (matcher.find()) return matcher.group(1);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        throw new BaobabValidationException("Cannot find the baobab-parent version in " + root.resolve("pom.xml"));
    }

    /** The built Desk the server serves. */
    public Path deskBrowser() {
        return builtFramework() ? runtime.resolve("desk/browser") : root.resolve(Builds.deskOutput()).resolve("browser");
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
        if (builtFramework()) {
            Path jar = runtime.resolve("baobab-server/server.jar");
            return Files.isRegularFile(jar) ? jar : null;
        }
        // Builds of earlier versions can stay in target; the clone's own version wins, then the newest.
        try (var jars = Files.list(root.resolve("baobab-server/target"))) {
            List<Path> built = jars.filter(jar -> jar.getFileName().toString().matches("baobab-server-.*\\.jar"))
                    .filter(jar -> !jar.getFileName().toString().endsWith("-plain.jar")).toList();
            String own;
            try {
                own = "baobab-server-" + frameworkVersion() + ".jar";
            } catch (RuntimeException unknownVersion) {
                own = "";
            }
            String ownJar = own;
            return built.stream().filter(jar -> jar.getFileName().toString().equals(ownJar)).findFirst()
                    .or(() -> built.stream().max(Comparator.comparingLong(jar -> jar.toFile().lastModified()))).orElse(null);
        } catch (IOException missing) {
            return null;
        }
    }

    /** Apps that are installed, on or off, in install order: an app turned off stays loaded and is closed while off. */
    public List<InstalledAppEntry> loadedApps() {
        Path file = dataDir().resolve("installed-apps.json");
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try {
            InstalledAppsState state = BaobabJsonUtils.fromJson(Files.readString(file), InstalledAppsState.class);
            return state.apps().stream().filter(InstalledAppEntry::installed)
                    .sorted(Comparator.comparingInt(InstalledAppEntry::installOrder)).toList();
        } catch (IOException | RuntimeException unreadable) {
            throw new BaobabConfigurationException("Cannot read " + file + ": " + unreadable.getMessage(), unreadable);
        }
    }

    /** Runs {@code work} while no other baobab command changes this workspace. */
    public <T> T exclusively(Supplier<T> work) {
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
