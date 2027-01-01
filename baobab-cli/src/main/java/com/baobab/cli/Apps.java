package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppDependencies;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.InstalledAppsState;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.baobab.core.utils.BaobabJsonUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/** The apps in {@code baobab-apps} and the workspace's record of which are installed and on. */
final class Apps {

    private Apps() {
    }

    /** An app's manifest: under src/main/resources in its source, at the root of a built app package. */
    static Path manifestPath(Path module) {
        Path source = module.resolve("src/main/resources/baobab-app.json");
        Path built = module.resolve("baobab-app.json");
        return !Files.isRegularFile(source) && Files.isRegularFile(built) ? built : source;
    }

    static BaobabAppManifest read(Path module) {
        Path file = manifestPath(module);
        try {
            return BaobabJsonUtils.fromJson(Files.readString(file), BaobabAppManifest.class);
        } catch (IOException | RuntimeException unreadable) {
            Throwable cause = unreadable.getCause() == null ? unreadable : unreadable.getCause();
            throw new BaobabConfigurationException(file + " is not a valid app manifest: " + cause.getMessage(), unreadable);
        }
    }

    /** Every app folder in the workspace, by folder. */
    static Map<Path, BaobabAppManifest> present(Workspace workspace) {
        Map<Path, BaobabAppManifest> apps = new LinkedHashMap<>();
        if (!Files.isDirectory(workspace.apps())) return apps;
        try (Stream<Path> folders = Files.list(workspace.apps())) {
            for (Path module : folders.sorted().toList()) {
                if (Files.isRegularFile(manifestPath(module))) apps.put(module, read(module));
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return apps;
    }

    /** The app named by its id, folder, artifact or label. */
    static Map.Entry<Path, BaobabAppManifest> find(Workspace workspace, String name) {
        return present(workspace).entrySet().stream()
                .filter(app -> List.of(app.getValue().appId(), app.getValue().appName(), app.getValue().artifactId(),
                        app.getValue().appLabel(), app.getKey().getFileName().toString()).contains(name))
                .findFirst().orElseThrow(() -> new BaobabValidationException("There is no app " + name + " in " + workspace.apps()
                        + ". `baobab app list` shows them."));
    }

    static InstalledAppsState state(Workspace workspace) {
        Path file = workspace.dataDir().resolve("installed-apps.json");
        try {
            return Files.isRegularFile(file) ? BaobabJsonUtils.fromJson(Files.readString(file), InstalledAppsState.class)
                    : new InstalledAppsState(1, List.of());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void save(Workspace workspace, List<InstalledAppEntry> apps) {
        Path file = workspace.dataDir().resolve("installed-apps.json");
        List<InstalledAppEntry> ordered = apps.stream().sorted(Comparator.comparingInt(InstalledAppEntry::installOrder)).toList();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, BaobabJsonUtils.toPrettyJson(new InstalledAppsState(1, ordered)) + "\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** Records the app as installed and on; an app new to the workspace loads after the others. */
    /** The document types an app folder ships: the names of its definition files. */
    static Set<String> documentTypes(Path module) {
        Set<String> names = new TreeSet<>();
        try (Stream<Path> files = Files.walk(module)) {
            files.filter(file -> file.getFileName().toString().endsWith(".bresource.json"))
                    .filter(file -> file.getParent() != null && file.getParent().getFileName().toString().equals("metadata"))
                    .filter(file -> !file.toString().replace('\\', '/').contains("/target/"))
                    .forEach(file -> names.add(file.getFileName().toString().replace(".bresource.json", "")));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return names;
    }

    static void install(Workspace workspace, BaobabAppManifest app, boolean sampleData) {
        List<InstalledAppEntry> apps = new ArrayList<>(state(workspace).apps());
        InstalledAppEntry previous = apps.stream().filter(entry -> entry.appId().equals(app.appId())).findFirst().orElse(null);
        int order = previous != null ? previous.installOrder()
                : apps.stream().mapToInt(InstalledAppEntry::installOrder).max().orElse(0) + 10;
        apps.removeIf(entry -> entry.appId().equals(app.appId()));
        apps.add(new InstalledAppEntry(app.appId(), app.artifactId(), true, true, order, sampleData));
        save(workspace, apps);
    }

    /** Records the app as uninstalled; installing it again asks afresh for its sample records. */
    static void uninstall(Workspace workspace, String appId) {
        save(workspace, state(workspace).apps().stream().map(entry -> entry.appId().equals(appId)
                ? new InstalledAppEntry(entry.appId(), entry.artifactId(), false, false, entry.installOrder(), false) : entry).toList());
    }

    /** Turns an installed app off or on, keeping its records; false when it already was as asked. */
    static boolean setEnabled(Workspace workspace, String appId, boolean on) {
        List<InstalledAppEntry> apps = state(workspace).apps();
        InstalledAppEntry found = apps.stream().filter(entry -> entry.appId().equals(appId) && entry.installed()).findFirst()
                .orElseThrow(() -> new BaobabValidationException(appId + " is not installed. See baobab app list."));
        if (found.enabled() == on) return false;
        save(workspace, apps.stream().map(entry -> entry == found
                ? new InstalledAppEntry(entry.appId(), entry.artifactId(), on, true, entry.installOrder(), entry.sampleData()) : entry).toList());
        return true;
    }

    /** The manifests of the apps that are on. */
    static List<BaobabAppManifest> enabled(Workspace workspace) {
        List<BaobabAppManifest> apps = new ArrayList<>();
        for (InstalledAppEntry entry : workspace.loadedApps()) {
            Path module = workspace.apps().resolve(entry.artifactId());
            if (Files.isRegularFile(manifestPath(module))) apps.add(read(module));
        }
        return apps;
    }

    /** Refuses a change that would leave an app without the apps it needs. */
    static void requireDependencies(List<BaobabAppManifest> resulting, String hint) {
        List<String> problems = BaobabAppDependencies.unmet(resulting);
        if (!problems.isEmpty()) {
            throw new BaobabValidationException("Unmet app dependencies: " + String.join("; ", problems) + ". " + hint);
        }
    }

    static List<BaobabAppManifest> with(List<BaobabAppManifest> current, BaobabAppManifest added) {
        List<BaobabAppManifest> apps = new ArrayList<>(current.stream().filter(app -> !app.appId().equals(added.appId())).toList());
        apps.add(added);
        return apps;
    }

    static List<BaobabAppManifest> without(List<BaobabAppManifest> current, String appId) {
        return current.stream().filter(app -> !app.appId().equals(appId)).toList();
    }

    static boolean shipsSampleData(Path module) {
        Path folder = manifestPath(module).resolveSibling("baobab/data/sample");
        if (!Files.isDirectory(folder)) return false;
        try (Stream<Path> files = Files.list(folder)) {
            return files.anyMatch(file -> file.toString().endsWith(".json"));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
