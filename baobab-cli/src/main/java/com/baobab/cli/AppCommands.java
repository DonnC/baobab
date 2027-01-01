package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

/** The apps of a workspace. */
@Command(name = "app", description = "The apps in this workspace.", subcommands = {AppCommands.ListApps.class,
        AppCommands.Create.class, AppCommands.Build.class, AppCommands.Install.class, AppCommands.Disable.class, AppCommands.Enable.class, AppCommands.Uninstall.class, AppDataExport.class})
final class AppCommands {

    static final String LOAD_HINT = "Run `baobab up` to load it.";

    @Command(name = "list", description = "List the apps in baobab-apps and whether each is on, or with --catalog the apps you can install by name.")
    static final class ListApps implements Callable<Integer> {
        @Option(names = "--catalog", arity = "0..1", fallbackValue = "", paramLabel = "URL_OR_FILE",
                description = "List the apps in the catalog instead (default: Baobab's, or BAOBAB_APP_CATALOG).")
        String catalog;

        @Override
        public Integer call() {
            if (catalog != null) return catalogApps();
            Workspace workspace = Workspace.current();
            Set<String> loaded = workspace.loadedApps().stream().filter(InstalledAppEntry::enabled)
                    .map(InstalledAppEntry::artifactId).collect(Collectors.toSet());
            List<List<String>> rows = new ArrayList<>();
            for (Map.Entry<Path, BaobabAppManifest> entry : Apps.present(workspace).entrySet()) {
                BaobabAppManifest app = entry.getValue();
                rows.add(List.of(app.appId(), app.appLabel(), app.version(), loaded.contains(app.artifactId()) ? "on" : "off",
                        app.author() == null ? "-" : app.author(), needs(app)));
            }
            if (rows.isEmpty()) {
                Terminal.say("No apps yet. Make one with: baobab app create");
                return 0;
            }
            Terminal.table(List.of("App", "Label", "Version", "State", "Author", "Needs"), rows);
            return 0;
        }

        private Integer catalogApps() {
            String location = AppCatalog.location(catalog);
            List<List<String>> rows = new ArrayList<>();
            for (AppCatalog.Entry app : AppCatalog.load(location).apps()) {
                rows.add(List.of(app.name(), app.label() == null ? "-" : app.label(),
                        app.latest().map(AppCatalog.Release::version).orElse("-"),
                        app.latest().map(AppCatalog.Release::baobab).filter(v -> v != null && !v.isBlank()).orElse("-"),
                        app.description() == null ? "-" : app.description()));
            }
            if (rows.isEmpty()) {
                Terminal.say("The catalog at " + location + " lists no apps.");
                return 0;
            }
            Terminal.table(List.of("Name", "Label", "Latest", "Built with Baobab", "Description"), rows);
            Terminal.say("Install one with: baobab app install NAME, or NAME@VERSION.");
            return 0;
        }

        private static String needs(BaobabAppManifest app) {
            String needs = app.dependencies().stream().filter(name -> !name.startsWith("baobab-core") && !name.startsWith("baobab-server"))
                    .collect(Collectors.joining(", "));
            return needs.isEmpty() ? "-" : needs;
        }
    }

    @Command(name = "create", description = "Make a new app in baobab-apps.")
    static final class Create implements Callable<Integer> {
        @Parameters(arity = "0..1", paramLabel = "NAME", description = "The app's name, such as \"Customer Visits\".")
        String name;

        @Option(names = "--description", description = "One line on what the app is for.")
        String description;

        @Option(names = "--package", description = "Its Java package, such as com.example.visits.")
        String javaPackage;

        @Option(names = "--label", description = "The name people see in Desk (default: the app's name).")
        String label;

        @Option(names = "--author", description = "Who owns the app (default: your git name).")
        String author;

        @Option(names = "--email", description = "How to reach the author (default: your git email).")
        String email;

        @Option(names = "--needs", split = ",", paramLabel = "APP", description = "Apps this app builds on, already in baobab-apps.")
        List<String> needs = List.of();

        @Override
        public Integer call() {
            Workspace workspace = Project.currentOrCreate();
            workspace.requireDevelopment("app create");
            String appName = Terminal.ask("App name", name, "the app's name");
            String slug = AppTemplate.slug(appName);
            AppTemplate template = new AppTemplate(appName, slug,
                    Terminal.ask("Description", description, "--description"),
                    Terminal.ask("Java package", javaPackage == null ? "com.example." + slug.replace('-', '_') : javaPackage, "--package"),
                    label == null ? appName.strip() : label.strip(),
                    Terminal.ask("Author", author == null ? Shell.output("git", "config", "user.name") : author, "--author"),
                    Terminal.ask("Author email", email == null ? Shell.output("git", "config", "user.email") : email, "--email"),
                    needs.stream().map(need -> Apps.find(workspace, need).getValue()).toList());
            Path module = template.write(workspace);
            Apps.install(workspace, Apps.read(module), false);
            Terminal.ok("Created " + template.appLabel() + " in " + workspace.root().relativize(module) + ". " + LOAD_HINT);
            return 0;
        }
    }

    @Command(name = "install", description = "Install an app from a git repository, a folder or a release zip.")
    static final class Install implements Callable<Integer> {
        @Parameters(paramLabel = "SOURCE", description = {"A git URL, a folder, a .zip, an app already in baobab-apps,",
                "or an app in the catalog by name: expenses, or expenses@1.2.0 for one version."})
        String source;

        @Option(names = "--catalog", paramLabel = "URL_OR_FILE", description = "The catalog to find apps by name in (default: Baobab's, or BAOBAB_APP_CATALOG).")
        String catalog;

        @Option(names = "--branch", description = "The git branch or tag to install.")
        String branch;

        @Option(names = "--sample-data", negatable = true, description = "Load the app's sample records. Asked when the app ships some.")
        Boolean sampleData;

        @Override
        public Integer call() {
            Workspace workspace = Project.currentOrCreate();
            if (workspace.isServer()) {
                return workspace.exclusively(() -> {
                    BaobabAppManifest app = AppPackage.install(workspace, Path.of(source).toAbsolutePath(), sampleData);
                    Terminal.ok("Installed " + app.appLabel() + " " + app.version() + ". Start the server to load it: bin/baobab-server, or your service.");
                    return 0;
                });
            }
            return workspace.exclusively(() -> {
                var named = catalog == null ? Optional.<String[]>empty() : AppCatalog.named(source);
                Path module = named.isPresent() ? AppSources.fromCatalog(workspace, named.get()[0], named.get()[1], catalog)
                        : AppSources.fetch(workspace, source, branch);
                BaobabAppManifest app = Apps.read(module);
                boolean sample = Apps.shipsSampleData(module)
                        && (sampleData != null ? sampleData : Terminal.interactive() && Terminal.confirm("Load " + app.appLabel() + "'s sample records?", false, "--sample-data"));
                Apps.install(workspace, app, sample);
                Terminal.ok("Installed " + app.appLabel() + " " + app.version() + (sample ? " with its sample records" : "") + ". " + LOAD_HINT);
                return 0;
            });
        }
    }

    @Command(name = "build", description = {"Build an app into one package for servers: its code, its portals' builds and the libraries it brings.",
            "The package records the Baobab version it was built with; servers on later versions install it too."})
    static final class Build implements Callable<Integer> {
        @Parameters(paramLabel = "APP", description = "The app to build.")
        String name;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            return workspace.exclusively(() -> {
                Path zip = AppPackage.build(workspace, name);
                Terminal.ok("Built " + workspace.root().relativize(zip) + " with Baobab " + workspace.frameworkVersion() + ".");
                Terminal.say("Install it on a server, in its folder: baobab app install " + zip.getFileName());
                return 0;
            });
        }
    }

    @Command(name = "uninstall", description = "Remove an app and all the records and files it made. Baobab must be stopped.")
    static final class Uninstall implements Callable<Integer> {
        @Parameters(paramLabel = "APP", description = "The app to remove.")
        String name;

        @Option(names = "--no-backup", description = "Skip the backup taken first.")
        boolean noBackup;

        @Option(names = {"-y", "--yes"}, description = "Do not ask for confirmation.")
        boolean yes;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            return workspace.exclusively(() -> {
                Map.Entry<Path, BaobabAppManifest> found = Apps.find(workspace, name);
                BaobabAppManifest app = found.getValue();
                if (LocalServer.serving(workspace)) {
                    throw new BaobabValidationException("Stop Baobab first, so nothing writes while the app's data is removed: baobab down");
                }
                List<BaobabAppManifest> enabled = Apps.enabled(workspace);
                Apps.requireDependencies(Apps.without(enabled, app.appId()), "Uninstall the apps that need " + app.appId() + " first.");
                if (!yes && !Terminal.confirm("Remove " + app.appLabel() + " and every record and file it made?", false, "--yes")) {
                    Terminal.say("Nothing was changed.");
                    return 1;
                }
                if (!noBackup) Terminal.ok("Backed up to " + Backups.create(workspace, null, true));
                Map<String, Object> removed = AppPurge.purge(workspace, found.getKey(), app);
                Apps.uninstall(workspace, app.appId());
                if (workspace.isServer()) RuntimeLayout.writeArguments(workspace);
                Terminal.ok("Uninstalled " + app.appLabel() + ": " + AppPurge.describe(removed) + ". Its "
                        + (workspace.isServer() ? "files stay" : "source stays") + " in " + workspace.root().relativize(found.getKey()) + ".");
                return 0;
            });
        }
    }

    @Command(name = "disable", description = {"Turn an app off without removing it: its records, files and settings stay.",
            "Its screens, document types, jobs, hooks and workflows are gone from the next start. Refused while an app that is on needs it."})
    static final class Disable implements Callable<Integer> {
        @Parameters(paramLabel = "APP", description = "The app to turn off.")
        String name;

        @Override
        public Integer call() {
            return Switch.turn(name, false);
        }
    }

    @Command(name = "enable", description = {"Turn an app that was turned off on again, as it was.",
            "Its scheduled jobs run again from their next time, without catching up the runs missed."})
    static final class Enable implements Callable<Integer> {
        @Parameters(paramLabel = "APP", description = "The app to turn on.")
        String name;

        @Override
        public Integer call() {
            return Switch.turn(name, true);
        }
    }

    private static final class Switch {
        static int turn(String name, boolean on) {
            Workspace workspace = Workspace.current();
            return workspace.exclusively(() -> {
                BaobabAppManifest app = Apps.find(workspace, name).getValue();
                List<BaobabAppManifest> enabled = Apps.enabled(workspace);
                if (on) Apps.requireDependencies(Apps.with(enabled, app), "Turn on the apps " + app.appLabel() + " needs first.");
                else Apps.requireDependencies(Apps.without(enabled, app.appId()), "Turn off the apps that need " + app.appLabel() + " first.");
                if (!Apps.setEnabled(workspace, app.appId(), on)) {
                    Terminal.say(app.appLabel() + " is already turned " + (on ? "on." : "off."));
                    return 0;
                }
                String when = workspace.isServer() || LocalServer.serving(workspace)
                        ? " A running Baobab applies it within 30 seconds, without a restart." : "";
                Terminal.ok(app.appLabel() + " is turned " + (on ? "on" : "off") + "." + when);
                return 0;
            });
        }
    }
}
