package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * An app's Angular portals, listed in its {@code baobab/portals.json}: built with the portal's own Angular and
 * staged into the app's resources, where the server serves them and releases carry them.
 */
final class Portals {

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]*");
    private static final Pattern PREFIX = Pattern.compile("/[a-z][a-z0-9-]*(/[a-z][a-z0-9-]*)*");
    private static final Set<String> FORBIDDEN = Set.of(".map", ".env", ".pem", ".key");
    static final String UI_COMPONENTS = "desk/projects/ui-angular";

    /** One portal: its app folder, id, URL prefix and source folder. */
    record Portal(Path module, String id, String prefix, Path source) {
        Path staged() {
            return module.resolve("src/main/resources/baobab/portals").resolve(id);
        }

        boolean angular() {
            return Files.isRegularFile(source.resolve("angular.json"));
        }

        boolean usesUiComponents() {
            try {
                Path packageJson = source.resolve("package.json");
                return Files.isRegularFile(packageJson) && Files.readString(packageJson).contains("\"@baobab/ui-angular\"");
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }
    }

    private Portals() {
    }

    /** The portals an app lists; none when it has no portals.json. */
    static List<Portal> of(Path module) {
        Path manifest = module.resolve("src/main/resources/baobab/portals.json");
        if (!Files.isRegularFile(manifest)) return List.of();
        Map<String, Object> payload;
        try {
            payload = BaobabJsonUtils.toMap(Files.readString(manifest));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        if (!Integer.valueOf(1).equals(payload.get("version")) || !(payload.get("portals") instanceof List<?> listed)) {
            throw new BaobabValidationException(manifest + " is not a portal list this version of Baobab reads.");
        }
        List<Portal> portals = new ArrayList<>();
        for (Object item : listed) {
            Map<?, ?> portal = item instanceof Map<?, ?> map ? map : Map.of();
            String id = String.valueOf(portal.get("id"));
            String prefix = String.valueOf(portal.get("prefix")).replaceAll("/+$", "");
            Path source = module.resolve(String.valueOf(portal.get("source"))).normalize();
            if (!NAME.matcher(id).matches() || !PREFIX.matcher(prefix).matches() || !source.startsWith(module)) {
                throw new BaobabValidationException("Portal " + id + " in " + manifest + " needs a lowercase id, a prefix such as /customer and a source inside the app.");
            }
            portals.add(new Portal(module, id, prefix, source));
        }
        return portals;
    }

    /** Builds the portal with its own Angular, then stages the result into the app. Returns the exit code. */
    static int build(Workspace workspace, Portal portal, Path log) {
        return build(workspace, portal, log, true);
    }

    /** Installs the portal's packages and the shared components it uses; with {@code compile}, builds and stages it too. */
    static int build(Workspace workspace, Portal portal, Path log, boolean compile) {
        if (!Files.isDirectory(portal.source())) throw new BaobabValidationException("The source of portal " + portal.id() + " is missing: " + portal.source());
        Path node = Shell.require("node", "Install Node.js 22.22.3, 24.15 or 26 to build portals.");
        // In a project the components come compiled, with the runtime.
        if (portal.usesUiComponents() && !workspace.isProject()) {
            int exit = buildUiComponents(workspace, node, log);
            if (exit != 0) return exit;
        }
        if (!Files.isRegularFile(portal.source().resolve("node_modules/@angular/cli/bin/ng.js"))) {
            if (!Files.isRegularFile(portal.source().resolve("package-lock.json"))) {
                throw new BaobabValidationException("Portal " + portal.id() + " needs a package-lock.json, so every build installs the same packages.");
            }
            Path npm = Shell.require("npm", "Install Node.js to build portals.");
            // A file dependency links the framework's single portal SDK instead of copying it.
            int exit = Shell.run(List.of(npm.toString(), "ci", "--install-links=false", "--no-audit", "--no-fund"), portal.source(), log);
            if (exit != 0) return exit;
        }
        if (!compile) return 0;
        Path output = portal.source().resolve("dist/baobab");
        int exit = Shell.run(List.of(node.toString(), "node_modules/@angular/cli/bin/ng.js", "build", "--base-href", portal.prefix() + "/",
                "--output-path", output.toString(), "--source-map=false"), portal.source(), log);
        if (exit != 0) return exit;
        stage(portal, Files.isRegularFile(output.resolve("browser/index.html")) ? output.resolve("browser") : output);
        return 0;
    }

    /** The shared Angular components, compiled with Desk's compiler when their sources are newer than the build. */
    static int buildUiComponents(Workspace workspace, Path node, Path log) {
        Path library = workspace.root().resolve(UI_COMPONENTS);
        Path built = library.resolve("dist/public-api.js");
        if (Files.isRegularFile(built) && Builds.snapshot(List.of(library.resolve("src"), library.resolve("package.json"), library.resolve("tsconfig.json")))
                .values().stream().allMatch(time -> time <= built.toFile().lastModified())) {
            return 0;
        }
        Path desk = workspace.root().resolve("desk");
        AppSources.delete(library.resolve("dist"));
        return Shell.run(List.of(node.toString(), "node_modules/@angular/compiler-cli/bundles/src/bin/ngc.js", "-p",
                library.resolve("tsconfig.json").toString()), desk, log);
    }

    /** Copies a build into the app: assets first, the entry page last, then removes files of older builds. */
    static void stage(Portal portal, Path build) {
        Path index = build.resolve("index.html");
        try {
            if (!Files.isRegularFile(index)) throw new BaobabConfigurationException("The build of portal " + portal.id() + " has no index.html in " + build);
            if (!Files.readString(index).matches("(?s).*<base\\s+href=[\"']" + Pattern.quote(portal.prefix() + "/") + "[\"']\\s*/?>.*")) {
                throw new BaobabConfigurationException("Portal " + portal.id() + " was not built for " + portal.prefix() + "/.");
            }
            List<Path> files;
            try (Stream<Path> walk = Files.walk(build)) {
                files = walk.toList();
            }
            for (Path file : files) {
                String relative = build.relativize(file).toString();
                if (Files.isSymbolicLink(file)) throw new BaobabValidationException("Portal builds must not contain links: " + relative);
                boolean hidden = Stream.of(relative.split("[/\\\\]")).anyMatch(part -> part.startsWith("."));
                if (Files.isRegularFile(file) && (hidden || FORBIDDEN.stream().anyMatch(relative::endsWith))) {
                    throw new BaobabValidationException("A portal must not publish source maps, hidden files or keys: " + relative);
                }
            }
            Path destination = portal.staged();
            Files.createDirectories(destination);
            Set<Path> kept = new HashSet<>();
            for (Path file : files) {
                if (!Files.isRegularFile(file) || file.equals(index)) continue;
                Path target = destination.resolve(build.relativize(file).toString());
                Files.createDirectories(target.getParent());
                Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                kept.add(target);
            }
            Path pending = destination.resolve(".index.html.pending");
            Files.copy(index, pending, StandardCopyOption.REPLACE_EXISTING);
            Files.move(pending, destination.resolve("index.html"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            kept.add(destination.resolve("index.html"));
            // The staged folder ships in the app's source and release, so it holds exactly one build.
            try (Stream<Path> walk = Files.walk(destination)) {
                for (Path file : walk.sorted(Comparator.reverseOrder()).toList()) {
                    if (Files.isRegularFile(file) && !kept.contains(file)) Files.delete(file);
                    else if (Files.isDirectory(file) && !file.equals(destination)) {
                        try (Stream<Path> left = Files.list(file)) {
                            if (left.findAny().isEmpty()) Files.delete(file);
                        }
                    }
                }
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
