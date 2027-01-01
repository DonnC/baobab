package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Angular portals inside apps: made with the real Angular CLI, served by the Baobab server, developed with Angular's dev server. */
@Command(name = "portal", description = "Make an app's Angular portal and work on it. `baobab up` builds portals.",
        subcommands = {PortalCommands.Create.class, PortalCommands.Dev.class})
final class PortalCommands {

    private static final Set<String> RESERVED = BaobabConstants.RESERVED_ADDRESSES;
    private static final List<String[]> SHARED_STYLES = List.of(
            new String[]{"tailwindcss", "@import \"tailwindcss\";"},
            new String[]{"@baobab/web/tokens.css", "@import \"@baobab/web/tokens.css\";"},
            new String[]{"@baobab/web/components.css", "@import \"@baobab/web/components.css\" layer(components);"},
            new String[]{"@baobab/web/tailwind-theme.css", "@import \"@baobab/web/tailwind-theme.css\";"});

    @Command(name = "create", description = "Make an Angular portal in an app, served by Baobab at its own address.")
    static final class Create implements Callable<Integer> {
        @Parameters(index = "0", paramLabel = "APP", description = "The app the portal belongs to.")
        String app;

        @Parameters(index = "1", paramLabel = "NAME", description = "A lowercase name, such as customer.")
        String name;

        @Option(names = "--prefix", description = "Its address, such as /customer (default: /NAME).")
        String prefix;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            workspace.requireDevelopment("portal create");
            Map.Entry<Path, BaobabAppManifest> owner = Apps.find(workspace, app);
            Path module = owner.getKey();
            String address = checkPrefix(workspace, prefix == null ? "/" + name : prefix);
            if (!name.matches("[a-z][a-z0-9-]*")) throw new BaobabValidationException("Use a lowercase portal name such as customer.");
            Path source = module.resolve("portals").resolve(name);
            if (Files.exists(source)) throw new BaobabValidationException("There is already a portal in " + source + ".");
            Path npx = Shell.require("npx", "Install Node.js to make a portal.");
            // The Angular CLI version Desk uses, run on its own: Desk's copy would treat Desk as the workspace.
            String version = angularVersion(workspace);
            if (Shell.interactive(List.of(npx.toString(), "--yes", "--package=@angular/cli@" + version, "ng", "new", name, "--directory", module.relativize(source).toString(),
                    "--routing", "--style=css", "--ssr=false", "--skip-git", "--defaults", "--skip-install=true"), module, Map.of()) != 0) {
                throw new BaobabConfigurationException("Angular could not make the portal.");
            }
            configure(workspace, source, address);
            register(module, name, address, source);
            Path npm = Shell.require("npm", "Install Node.js to make a portal.");
            if (Shell.interactive(List.of(npm.toString(), "install", "--install-links=false", "--no-audit", "--no-fund"), source, Map.of()) != 0) {
                throw new BaobabConfigurationException("Installing the portal's packages failed. Run `npm install --install-links=false` in " + source + ".");
            }
            Terminal.ok("Made the " + name + " portal in " + workspace.root().relativize(source) + ", served at " + address + "/.");
            Terminal.say("Work on it: baobab portal dev " + owner.getValue().appId() + " " + name + ". `baobab up` builds it into the app.");
            return 0;
        }
    }

    @Command(name = "dev", description = "Run a portal on Angular's dev server, reloading as you edit, with API calls sent to Baobab. Ctrl+C stops it.")
    static final class Dev implements Callable<Integer> {
        @Parameters(index = "0", paramLabel = "APP", description = "The app the portal belongs to.")
        String app;

        @Parameters(index = "1", paramLabel = "NAME", description = "The portal.")
        String name;

        @Option(names = "--port", defaultValue = "4300", description = "Its local port (default: ${DEFAULT-VALUE}).")
        int port;

        @Option(names = "--url", defaultValue = "${env:BAOBAB_URL:-http://127.0.0.1:8080}", description = "The running Baobab (default: ${DEFAULT-VALUE}).")
        String url;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            workspace.requireDevelopment("portal dev");
            Path module = Apps.find(workspace, app).getKey();
            Portals.Portal portal = Portals.of(module).stream().filter(item -> item.id().equals(name)).findFirst()
                    .orElseThrow(() -> new BaobabValidationException(app + " has no portal " + name + "."));
            if (port < 1024 || port > 65535) throw new BaobabValidationException("Choose a port between 1024 and 65535.");
            requireReady(url);
            Path log = workspace.log("portal-dev");
            if (Portals.build(workspace, portal, log, false) != 0) throw new BaobabConfigurationException("Preparing the portal failed. Full log: " + log);
            String target = url.replaceAll("/+$", "");
            Map<String, Object> route = Map.of("target", target, "secure", target.startsWith("https://"));
            Path proxy = portal.source().resolve(".baobab-proxy.json");
            write(proxy, BaobabJsonUtils.toPrettyJson(Map.of("/api/**", route, "/files/**", route)));
            Terminal.say("Portal at http://127.0.0.1:" + port + portal.prefix() + "/ (Ctrl+C stops it)");
            return Shell.interactive(List.of(Shell.require("node", "Install Node.js.").toString(), "node_modules/@angular/cli/bin/ng.js", "serve",
                    "--host", "127.0.0.1", "--port", String.valueOf(port), "--serve-path", portal.prefix(), "--proxy-config", proxy.toString()),
                    portal.source(), Map.of());
        }
    }

    /** A free address that is not one of Baobab's own and does not overlap another portal or an app's web page. */
    static String checkPrefix(Workspace workspace, String wanted) {
        String prefix = wanted.replaceAll("/+$", "");
        if (!prefix.matches("/[a-z][a-z0-9-]*(/[a-z][a-z0-9-]*)*") || RESERVED.contains(prefix.split("/")[1])) {
            throw new BaobabValidationException("Use an address such as /customer or /partners/supplier, not one of Baobab's own (" + String.join(", ", RESERVED.stream().sorted().toList()) + ").");
        }
        for (Path module : Apps.present(workspace).keySet()) {
            for (Portals.Portal other : Portals.of(module)) {
                if (other.prefix().equals(prefix) || other.prefix().startsWith(prefix + "/") || prefix.startsWith(other.prefix() + "/")) {
                    throw new BaobabValidationException(prefix + " overlaps the " + other.id() + " portal at " + other.prefix() + ".");
                }
            }
            Path pages = module.resolve("src/main/resources/baobab/web-pages");
            if (!Files.isDirectory(pages)) continue;
            try (Stream<Path> files = Files.list(pages)) {
                for (Path page : files.filter(file -> file.toString().endsWith(".webpage.json")).toList()) {
                    String route = String.valueOf(BaobabJsonUtils.toMap(Files.readString(page)).getOrDefault("route_path", "")).replaceAll("/+$", "");
                    if (route.equals(prefix) || route.startsWith(prefix + "/")) throw new BaobabValidationException(prefix + " would hide the web page at " + route + ".");
                }
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }
        return prefix;
    }

    /** The Angular version Desk is built with: Desk's installed CLI in a clone, the components' Angular in a project. */
    private static String angularVersion(Workspace workspace) {
        if (workspace.isProject()) {
            Path recorded = workspace.uiAngularPackage().resolveSibling("angular-cli.version");
            if (!Files.isRegularFile(recorded)) throw new BaobabConfigurationException("This Baobab runtime does not record its Angular version. Delete it from " + Project.runtimes() + " to download it again.");
            return read(recorded).strip();
        }
        Path angular = workspace.root().resolve("desk/node_modules/@angular/cli/package.json");
        if (!Files.isRegularFile(angular)) throw new BaobabConfigurationException("Desk's packages are not installed yet. Run `baobab up` once first.");
        return String.valueOf(BaobabJsonUtils.toMap(read(angular)).get("version"));
    }

    /** Links the framework's portal SDK and components instead of copying them, and sets up Tailwind and the address. */
    @SuppressWarnings("unchecked")
    static void configure(Workspace workspace, Path source, String prefix) {
        try {
            Path packageFile = source.resolve("package.json");
            Map<String, Object> packageJson = BaobabJsonUtils.toMap(Files.readString(packageFile));
            Map<String, Object> dependencies = (Map<String, Object>) packageJson.computeIfAbsent("dependencies", key -> new LinkedHashMap<>());
            dependencies.put("@baobab/web", link(source, workspace.webPackage()));
            dependencies.put("@baobab/ui-angular", link(source, workspace.uiAngularPackage()));
            // The versions of Angular's shared libraries the components are built with.
            Map<String, Object> peers = (Map<String, Object>) BaobabJsonUtils.toMap(Files.readString(workspace.uiAngularPackage().resolve("package.json"))).get("peerDependencies");
            for (String shared : List.of("@angular/aria", "@angular/cdk")) dependencies.putIfAbsent(shared, peers.get(shared));
            Map<String, Object> development = (Map<String, Object>) packageJson.computeIfAbsent("devDependencies", key -> new LinkedHashMap<>());
            development.putIfAbsent("tailwindcss", "^4.1.0");
            development.putIfAbsent("@tailwindcss/postcss", "^4.1.0");
            development.putIfAbsent("postcss", "^8.5.0");
            write(packageFile, BaobabJsonUtils.toPrettyJson(packageJson));
            write(source.resolve(".postcssrc.json"), BaobabJsonUtils.toPrettyJson(Map.of("plugins", Map.of("@tailwindcss/postcss", Map.of()))));

            Path styles = source.resolve("src/styles.css");
            String css = Files.isRegularFile(styles) ? Files.readString(styles) : "";
            List<String> missing = new ArrayList<>();
            for (String[] style : SHARED_STYLES) if (!css.contains("@import \"" + style[0] + "\"")) missing.add(style[1]);
            write(styles, String.join("\n", missing) + "\n\n" + css.stripLeading());

            Path index = source.resolve("src/index.html");
            if (Files.isRegularFile(index)) write(index, Files.readString(index).replace("<base href=\"/\">", "<base href=\"" + prefix + "/\">"));

            // Linked components must use the portal's own Angular: builds keep their linked path.
            Path angularFile = source.resolve("angular.json");
            Map<String, Object> angular = BaobabJsonUtils.toMap(Files.readString(angularFile));
            for (Object project : ((Map<String, Object>) angular.getOrDefault("projects", Map.of())).values()) {
                Map<String, Object> targets = (Map<String, Object>) ((Map<String, Object>) project).getOrDefault("architect",
                        ((Map<String, Object>) project).getOrDefault("targets", Map.of()));
                if (targets.get("build") instanceof Map<?, ?> build) {
                    ((Map<String, Object>) ((Map<String, Object>) build).computeIfAbsent("options", key -> new LinkedHashMap<>())).put("preserveSymlinks", true);
                    // A production build would add an inline script to switch its styles on; a page whose security policy
                    // allows no inline script would then stay unstyled. The stylesheet loads as a normal link instead.
                    Map<String, Object> configurations = (Map<String, Object>) ((Map<String, Object>) build)
                            .computeIfAbsent("configurations", key -> new LinkedHashMap<>());
                    Map<String, Object> production = (Map<String, Object>) configurations.computeIfAbsent("production", key -> new LinkedHashMap<>());
                    production.put("optimization", Map.of("scripts", true, "fonts", true,
                            "styles", Map.of("minify", true, "inlineCritical", false)));
                }
            }
            write(angularFile, BaobabJsonUtils.toPrettyJson(angular));

            Path tests = source.resolve("tsconfig.spec.json");
            if (Files.isRegularFile(tests) && !Files.readString(tests).contains("@baobab/ui-angular")) {
                // Angular's own file has comments, so it is edited as text.
                String components = source.relativize(workspace.uiAngularPackage().resolve("dist/public-api")).toString().replace('\\', '/');
                Matcher options = Pattern.compile("(\"compilerOptions\"\\s*:\\s*\\{)").matcher(Files.readString(tests));
                write(tests, options.replaceFirst("$1" + Matcher.quoteReplacement("\n    \"paths\": {\"@baobab/ui-angular\": [\"" + components + "\"]},")));
            }
            Path guide = source.resolve("README.md");
            String existing = Files.isRegularFile(guide) ? Files.readString(guide) : "";
            write(guide, existing + "\n\n## In Baobab\n\nCall Baobab with `BaobabApi` from `@baobab/web`, and use the `<bb-…>` components of "
                    + "`@baobab/ui-angular` and the `bb-` classes of `@baobab/web` to look like the rest of Baobab. `baobab up` builds this portal "
                    + "into its app, served at `" + prefix + "/`; `baobab portal dev` runs it with live reload while you work.\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** Lists the portal in its app's portals.json. */
    @SuppressWarnings("unchecked")
    static void register(Path module, String name, String prefix, Path source) {
        Path manifest = module.resolve("src/main/resources/baobab/portals.json");
        try {
            List<Object> portals = new ArrayList<>(Files.isRegularFile(manifest)
                    ? (List<Object>) BaobabJsonUtils.toMap(Files.readString(manifest)).getOrDefault("portals", List.of()) : List.of());
            Map<String, Object> portal = new LinkedHashMap<>();
            portal.put("id", name);
            portal.put("prefix", prefix);
            portal.put("source", module.relativize(source).toString().replace('\\', '/'));
            portal.put("metadata", Map.of());
            portals.add(portal);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("version", 1);
            payload.put("portals", portals);
            Files.createDirectories(manifest.getParent());
            write(manifest, BaobabJsonUtils.toPrettyJson(payload));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void requireReady(String url) {
        try {
            HttpResponse<String> answer = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url.replaceAll("/+$", "") + "/actuator/health/readiness"))
                    .timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() == 200 && answer.body().contains("UP")) return;
        } catch (IOException | IllegalArgumentException unreachable) {
            // Reported below.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        throw new BaobabConfigurationException("The portal needs a running Baobab at " + url + ". Start it with: baobab up");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static String link(Path from, Path to) {
        return "file:" + from.relativize(to.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    private static void write(Path file, String text) {
        try {
            Files.writeString(file, text.endsWith("\n") ? text : text + "\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
