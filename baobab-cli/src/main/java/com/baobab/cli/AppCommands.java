package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.baobab.core.utils.BaobabJsonUtils;
import picocli.CommandLine.Command;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The apps of a workspace. */
@Command(name = "app", description = "The apps in this workspace.", subcommands = AppCommands.ListApps.class)
final class AppCommands {

    @Command(name = "list", description = "List the apps in baobab-apps and whether each is on.")
    static final class ListApps implements Callable<Integer> {
        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            Set<String> loaded = workspace.loadedApps().stream().map(InstalledAppEntry::artifactId).collect(Collectors.toSet());
            List<List<String>> rows = new ArrayList<>();
            for (Path manifest : manifests(workspace)) {
                Map<String, Object> app = read(manifest);
                String artifact = String.valueOf(app.getOrDefault("artifact_id", manifest.getParent().getParent().getParent().getParent().getFileName()));
                rows.add(List.of(text(app, "app_id"), text(app, "app_label"), text(app, "version"),
                        loaded.contains(artifact) ? "on" : "off", text(app, "author"), needs(app)));
            }
            if (rows.isEmpty()) {
                Terminal.say("No apps yet.");
                return 0;
            }
            Terminal.table(List.of("App", "Label", "Version", "State", "Author", "Needs"), rows);
            return 0;
        }
    }

    static List<Path> manifests(Workspace workspace) {
        if (!Files.isDirectory(workspace.apps())) return List.of();
        try (Stream<Path> apps = Files.list(workspace.apps())) {
            return apps.map(app -> app.resolve("src/main/resources/baobab-app.json")).filter(Files::isRegularFile).sorted().toList();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    static Map<String, Object> read(Path manifest) {
        try {
            return BaobabJsonUtils.toMap(Files.readString(manifest));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static String text(Map<String, Object> app, String key) {
        Object value = app.get(key);
        return value == null || value.toString().isBlank() ? "-" : value.toString();
    }

    private static String needs(Map<String, Object> app) {
        Object dependencies = app.get("dependencies");
        if (!(dependencies instanceof List<?> list)) return "-";
        String needs = list.stream().map(String::valueOf).filter(name -> !name.equals("baobab-core") && !name.equals("baobab-server"))
                .collect(Collectors.joining(", "));
        return needs.isEmpty() ? "-" : needs;
    }
}
