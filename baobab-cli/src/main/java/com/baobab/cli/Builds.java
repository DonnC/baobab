package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.module.BaobabAppDependencies;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds what changed since it was last built: the framework, each loaded app and its Angular portals, and Desk. A part counts as changed
 * when the list of its source files or their times differ from the last successful build.
 */
final class Builds {

    static final String FRAMEWORK = "framework";
    static final String DESK = "desk";
    private static final Set<String> SKIPPED = Set.of("target", "node_modules", ".angular", "dist", "portals", ".git");
    private static final List<String> FRAMEWORK_SOURCES = Stream.of("baobab-core", "baobab-server", "extensions/baobab-ai",
            "sdk/java/rpa").flatMap(module -> Stream.of(module + "/pom.xml", module + "/src/main")).collect(
            Collectors.collectingAndThen(Collectors.toList(), list -> {
                list.addFirst("pom.xml");
                return List.copyOf(list);
            }));
    private static final List<String> DESK_SOURCES = List.of("src", "projects", "angular.json", "package.json",
            "package-lock.json", "tsconfig.json", "tsconfig.app.json", "node_modules/vant-flow/package.json");

    private final Workspace workspace;

    Builds(Workspace workspace) {
        this.workspace = workspace;
    }

    /** Where `baobab up` keeps the built Desk, relative to the workspace. */
    static String deskOutput() {
        return ".baobab/desk";
    }

    Path deskIndex() {
        return workspace.root().resolve(deskOutput()).resolve("browser/index.html");
    }

    /** The parts to build and their source files: the framework, `portal:<artifact>/<id>`, `app:<artifact>`, and Desk. */
    Map<String, List<Path>> parts(boolean desk) {
        Map<String, List<Path>> parts = new LinkedHashMap<>();
        // A project builds only its apps: the framework and Desk come built, from its runtime.
        if (!workspace.isProject()) parts.put(FRAMEWORK, FRAMEWORK_SOURCES.stream().map(workspace.root()::resolve).toList());
        for (InstalledAppEntry app : workspace.loadedApps()) {
            Path module = workspace.apps().resolve(app.artifactId());
            if (!Files.isRegularFile(module.resolve("pom.xml"))) continue;
            for (Portals.Portal portal : Portals.of(module)) {
                if (!portal.angular()) continue;
                List<Path> sources = new ArrayList<>(List.of(portal.source()));
                if (portal.usesUiComponents() && !workspace.isProject()) sources.add(workspace.root().resolve(Portals.UI_COMPONENTS).resolve("src"));
                parts.put("portal:" + app.artifactId() + "/" + portal.id(), sources);
            }
            parts.put("app:" + app.artifactId(), List.of(module.resolve("pom.xml"), module.resolve("src/main")));
        }
        if (desk && !workspace.isProject()) {
            parts.put(DESK, DESK_SOURCES.stream().map(workspace.root().resolve("desk")::resolve).toList());
        }
        return parts;
    }

    /** Every source file of a part with its modification time. */
    static Map<Path, Long> snapshot(List<Path> sources) {
        Map<Path, Long> files = new TreeMap<>();
        for (Path source : sources) {
            if (!Files.exists(source)) continue;
            try (Stream<Path> walk = Files.walk(source)) {
                walk.filter(Files::isRegularFile)
                        .filter(file -> source.relativize(file).getNameCount() == 0 || Stream.of(source.relativize(file).toString()
                                .split("[/\\\\]")).noneMatch(SKIPPED::contains))
                        .forEach(file -> {
                            try {
                                files.put(file, Files.getLastModifiedTime(file).toMillis());
                            } catch (IOException gone) {
                                // Deleted while listing; the next look sees it.
                            }
                        });
            } catch (IOException | UncheckedIOException gone) {
                // A folder removed while listing; the next look sees it.
            }
        }
        return files;
    }

    static String fingerprint(Map<Path, Long> snapshot) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            snapshot.forEach((file, time) -> digest.update((file + "\t" + time + "\n").getBytes()));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Parts whose sources differ from their last build, or whose output is missing. */
    List<String> changed(boolean desk) {
        Properties built = load();
        List<String> changed = new ArrayList<>();
        parts(desk).forEach((part, sources) -> {
            if (!fingerprint(snapshot(sources)).equals(built.getProperty(part)) || !output(part)) changed.add(part);
        });
        return withApps(changed);
    }

    /**
     * Apps compile against the framework, so a framework change rebuilds them too; an app packages its portals, so a
     * portal change rebuilds its app; and an app compiles against the apps it depends on (its manifest's
     * {@code dependencies}), so a change to one rebuilds its dependents, which would otherwise keep binaries built
     * against the old API. Framework first, then apps after the apps they need, each after its portals; Desk last.
     */
    List<String> withApps(List<String> changed) {
        List<String> ordered = new ArrayList<>();
        boolean framework = changed.contains(FRAMEWORK);
        if (framework) ordered.add(FRAMEWORK);
        List<String> parts = new ArrayList<>(parts(false).keySet());
        Set<String> rebuilt = new LinkedHashSet<>();
        for (String part : parts) {
            if (part.startsWith("app:") && (framework || changed.contains(part)
                    || changed.stream().anyMatch(other -> other.startsWith("portal:" + part.substring(4) + "/")))) rebuilt.add(part);
        }
        Map<String, List<String>> needs = appNeeds(parts);
        for (boolean grew = true; grew; ) {
            grew = false;
            for (var entry : needs.entrySet()) {
                if (!rebuilt.contains(entry.getKey()) && entry.getValue().stream().anyMatch(rebuilt::contains)) {
                    rebuilt.add(entry.getKey());
                    grew = true;
                }
            }
        }
        Set<String> done = new HashSet<>();
        List<String> waiting = parts.stream().filter(rebuilt::contains).collect(Collectors.toCollection(ArrayList::new));
        while (!waiting.isEmpty()) {
            // The first app, in install order, whose rebuilt dependencies are already built; a cycle takes the first.
            String next = waiting.stream().filter(app -> needs.getOrDefault(app, List.of()).stream()
                    .noneMatch(need -> rebuilt.contains(need) && !done.contains(need))).findFirst().orElse(waiting.get(0));
            parts.stream().filter(part -> part.startsWith("portal:" + next.substring(4) + "/") && changed.contains(part)).forEach(ordered::add);
            ordered.add(next);
            done.add(next);
            waiting.remove(next);
        }
        if (changed.contains(DESK)) ordered.add(DESK);
        return ordered;
    }

    /** For each app part, the app parts it depends on, from the manifests' dependencies. */
    private Map<String, List<String>> appNeeds(List<String> parts) {
        Map<String, String> partOfApp = new HashMap<>();
        Map<String, List<String>> declared = new LinkedHashMap<>();
        for (String part : parts) {
            if (!part.startsWith("app:")) continue;
            Path module = workspace.apps().resolve(part.substring(4));
            if (!Files.isRegularFile(Apps.manifestPath(module))) continue;
            try {
                var manifest = Apps.read(module);
                partOfApp.put(manifest.appId(), part);
                declared.put(part, manifest.dependencies() == null ? List.of() : manifest.dependencies());
            } catch (RuntimeException unreadable) {
                // An unreadable manifest is reported when the app is built; it adds no dependency here.
            }
        }
        Map<String, List<String>> needs = new LinkedHashMap<>();
        declared.forEach((part, dependencies) -> needs.put(part, dependencies.stream()
                .map(BaobabAppDependencies::appName).map(partOfApp::get).filter(Objects::nonNull).toList()));
        return needs;
    }

    private boolean output(String part) {
        if (part.equals(FRAMEWORK)) return workspace.serverJar() != null;
        if (part.equals(DESK)) return Files.isRegularFile(deskIndex());
        if (part.startsWith("portal:")) return Files.isRegularFile(portal(part).staged().resolve("index.html"));
        return Files.isDirectory(workspace.apps().resolve(part.substring(4)).resolve("target/classes"));
    }

    /** Builds the parts in order; stops at the first failure and says where its log is. */
    void build(List<String> parts) {
        Path log = workspace.log("build.out.log");
        try {
            Files.deleteIfExists(log);
        } catch (IOException ignored) {
            // A new log is appended to.
        }
        Map<String, List<Path>> sources = parts(parts.contains(DESK));
        // The server build packages vant-flow's skill from Desk's packages, and portals compile shared components
        // with Desk's compiler, so Desk's packages come first.
        if (!workspace.isProject() && (parts.contains(FRAMEWORK) || parts.contains(DESK) || parts.stream().anyMatch(part -> part.startsWith("portal:")))) {
            installDeskPackages(log);
        }
        for (String part : parts) {
            Map<Path, Long> before = snapshot(sources.getOrDefault(part, List.of()));
            Terminal.say(switch (part) {
                case FRAMEWORK -> "Building the framework...";
                case DESK -> "Building Desk...";
                default -> part.startsWith("portal:") ? "Building the " + part.substring(7) + " portal..." : "Building " + part.substring(4) + "...";
            });
            int exit = switch (part) {
                case FRAMEWORK -> Shell.run(maven("-pl", "baobab-server", "-am", "install"), workspace.root(), log);
                case DESK -> buildDesk(log);
                default -> part.startsWith("portal:") ? Portals.build(workspace, portal(part), log) : buildApp(part.substring(4), log);
            };
            if (exit != 0) {
                throw new BaobabConfigurationException("The build of " + part.replaceFirst("^(app|portal):", "") + " failed:\n"
                        + String.join("\n", errors(log)) + "\nFull log: " + log);
            }
            remember(part, fingerprint(before));
        }
    }

    /** The portal a `portal:<artifact>/<id>` part names. */
    private Portals.Portal portal(String part) {
        String[] names = part.substring(7).split("/", 2);
        return Portals.of(workspace.apps().resolve(names[0])).stream().filter(portal -> portal.id().equals(names[1])).findFirst()
                .orElseThrow(() -> new BaobabConfigurationException("Portal " + part.substring(7) + " is no longer listed."));
    }

    private List<String> maven(String... goals) {
        List<String> command = new ArrayList<>(List.of(workspace.mavenWrapper().toString(), "-q", "-B",
                "-Dmaven.test.skip=true"));
        command.addAll(List.of(goals));
        return command;
    }

    private int buildApp(String artifact, Path log) {
        Path module = workspace.apps().resolve(artifact);
        Path libraries = module.resolve("target/runtime-lib");
        deleteTree(libraries); // Maven only adds; a library left from an older version would clash.
        // Installed, so apps that depend on this one can build; its runtime libraries are loaded beside it.
        return Shell.run(maven("-f", module.resolve("pom.xml").toString(), "install", "dependency:copy-dependencies",
                "-DincludeScope=runtime", "-DoutputDirectory=" + libraries), workspace.root(), log);
    }

    private void installDeskPackages(Path log) {
        Path desk = workspace.root().resolve("desk");
        Path lock = desk.resolve("package-lock.json");
        Path installed = desk.resolve("node_modules/.package-lock.json");
        try {
            if (Files.isRegularFile(installed) && Files.getLastModifiedTime(installed).compareTo(Files.getLastModifiedTime(lock)) >= 0) {
                return;
            }
        } catch (IOException missing) {
            // Install below.
        }
        Terminal.say("Installing Desk's packages...");
        Path npm = Shell.require("npm", "Install Node.js 22.22.3, 24.15 or 26 to build Desk.");
        if (Shell.run(List.of(npm.toString(), "ci", "--no-audit", "--no-fund"), desk, log) != 0) {
            throw new BaobabConfigurationException("Installing Desk's packages failed. Full log: " + log);
        }
    }

    private int buildDesk(Path log) {
        Path desk = workspace.root().resolve("desk");
        Path node = Shell.require("node", "Install Node.js 22.22.3, 24.15 or 26 to build Desk.");
        deleteTree(workspace.root().resolve(deskOutput()));
        return Shell.run(List.of(node.toString(), "node_modules/@angular/cli/bin/ng.js", "build",
                "--configuration=production", "--base-href=/desk-ui/", "--source-map=false",
                "--output-path=" + workspace.root().resolve(deskOutput())), desk, log);
    }

    /** The lines of a build log that say what went wrong. */
    static List<String> errors(Path log) {
        List<String> lines = Shell.tail(log, 400);
        List<String> errors = lines.stream().filter(line -> line.contains("ERROR") || line.contains("error"))
                .map(line -> line.replaceAll("\u001b\\[[0-9;]*m", "")).limit(15).toList();
        return errors.isEmpty() ? lines.subList(Math.max(0, lines.size() - 15), lines.size()) : errors;
    }

    private Properties load() {
        Properties built = new Properties();
        Path file = workspace.state("builds.properties");
        if (Files.isRegularFile(file)) {
            try (var in = Files.newInputStream(file)) {
                built.load(in);
            } catch (IOException unreadable) {
                // Rebuild everything.
            }
        }
        return built;
    }

    void remember(String part, String fingerprint) {
        Properties built = load();
        built.setProperty(part, fingerprint);
        Path file = workspace.state("builds.properties");
        try {
            Files.createDirectories(file.getParent());
            try (var out = Files.newOutputStream(file)) {
                built.store(out, "What baobab up built last; delete this file to build everything again.");
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
