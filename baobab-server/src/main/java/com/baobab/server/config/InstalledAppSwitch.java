package com.baobab.server.config;

import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppDependencies;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabApps;
import com.baobab.core.module.InstalledAppsState;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Turns installed apps off and on by changing {@code .baobab/installed-apps.json}, the file Baobab reads at start to
 * know which apps to load. On a server folder it also updates {@code runtime/launch.args}, so the next start leaves the
 * app's jar out or puts it back. The Installed App record and an event with who changed it are written at once; the
 * next start finds them already as they should be.
 */
@Service
public class InstalledAppSwitch implements BaobabApps {

    static final String LAUNCH_ARGS = "runtime/launch.args";
    private static final String LOADER_PATH = "-Dloader.path=";

    private final BaobabWorkspaceLocator workspace;
    private final WorkspaceAppResourceLoader apps;
    private final InstalledAppStatePersistenceBootstrapper records;
    private final BaobabSecurityService security;

    public InstalledAppSwitch(BaobabWorkspaceLocator workspace, WorkspaceAppResourceLoader apps,
                              InstalledAppStatePersistenceBootstrapper records, BaobabSecurityService security) {
        this.workspace = workspace;
        this.apps = apps;
        this.records = records;
        this.security = security;
    }

    @Override
    public Change disable(String appId) {
        return turn(appId, false);
    }

    @Override
    public Change enable(String appId) {
        return turn(appId, true);
    }

    private synchronized Change turn(String appId, boolean on) {
        requireManager();
        if (appId == null || appId.isBlank()) throw new BaobabValidationException("Name the app.");
        List<WorkspaceAppResourceLoader.ConfiguredAppModule> configured = apps.configuredAppModules();
        WorkspaceAppResourceLoader.ConfiguredAppModule app = configured.stream()
                .filter(module -> module.manifest().appId().equalsIgnoreCase(appId.trim()) && module.entry().installed())
                .findFirst().orElseThrow(() -> new BaobabNotFoundException("Installed app", appId));
        String label = label(app.manifest());
        if (app.entry().enabled() == on) {
            return new Change(app.manifest().appId(), on, false, label + " is already turned " + (on ? "on." : "off."));
        }
        List<BaobabAppManifest> resulting = new ArrayList<>();
        for (WorkspaceAppResourceLoader.ConfiguredAppModule module : configured) {
            boolean enabled = module == app ? on : module.entry().installed() && module.entry().enabled();
            if (enabled) resulting.add(module.manifest());
        }
        List<String> unmet = BaobabAppDependencies.unmet(resulting);
        if (!unmet.isEmpty()) {
            throw new BaobabValidationException((on ? "Turn on the apps " + label + " needs first: " : "Other apps need " + label + ": ")
                    + String.join("; ", unmet) + (on ? "." : ". Turn them off first."));
        }
        writeState(app.entry().appId(), on);
        launchArguments(app, on);
        InstalledAppEntry entry = app.entry();
        records.record(new WorkspaceAppResourceLoader.ConfiguredAppModule(new InstalledAppEntry(entry.appId(), entry.artifactId(), on,
                entry.installed(), entry.installOrder(), entry.sampleData()), app.manifest(), app.moduleDir(), app.changelogFiles()),
                BaobabConstants.InstalledAppEvents.SOURCE_RUNNING_SERVER);
        return new Change(app.manifest().appId(), on, true, label + " is turned " + (on ? "on" : "off") + ". Restart Baobab to finish.");
    }

    /** Apps serve every workspace of the site, so only the main workspace's System Managers (or server code) turn them off. */
    private void requireManager() {
        var snapshot = security.currentSnapshot();
        if (snapshot.systemMode()) return;
        if (!snapshot.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                || !BaobabConstants.DEFAULT_TENANT.equals(TenantContext.requireTenantId())) {
            throw new BaobabPermissionDeniedException("Only a System Manager of the main workspace can turn apps off and on.");
        }
    }

    private void writeState(String appId, boolean on) {
        Path file = workspace.installedAppsStatePath();
        try {
            InstalledAppsState state = BaobabJsonUtils.fromJson(Files.readString(file), InstalledAppsState.class);
            List<InstalledAppEntry> changed = state.apps().stream().map(entry -> entry.appId().equals(appId)
                    ? new InstalledAppEntry(entry.appId(), entry.artifactId(), on, entry.installed(), entry.installOrder(), entry.sampleData())
                    : entry).toList();
            replace(file, BaobabJsonUtils.toPrettyJson(new InstalledAppsState(state.version(), changed)) + "\n");
        } catch (IOException error) {
            throw new UncheckedIOException("Could not change " + file, error);
        }
    }

    /** On a server folder: leaves the app's own jar out of the next start, or puts it back. Libraries it brought stay. */
    private void launchArguments(WorkspaceAppResourceLoader.ConfiguredAppModule app, boolean on) {
        Path root = workspace.workspaceRoot();
        Path file = root.resolve(LAUNCH_ARGS);
        if (!Files.isRegularFile(file)) return; // a development workspace: baobab up loads the apps that are on
        try {
            List<String> lines = new ArrayList<>(Files.readAllLines(file));
            String jar = root.relativize(appJar(app).toAbsolutePath().normalize()).toString().replace('\\', '/');
            int at = indexOf(lines);
            List<String> paths = new ArrayList<>(at < 0 ? List.of() : List.of(lines.get(at).substring(LOADER_PATH.length()).split(",")));
            paths.removeIf(path -> path.isBlank() || path.equals(jar));
            if (on) paths.add(0, jar);
            if (at >= 0 && paths.isEmpty()) {
                // Nothing left to load beside the server: start it on its own, as the CLI writes it then.
                List<String> plain = new ArrayList<>();
                for (String line : lines) {
                    if (line.startsWith(LOADER_PATH) || line.equals("org.springframework.boot.loader.launch.PropertiesLauncher")) continue;
                    plain.add(line.equals("-cp") ? "-jar" : line);
                }
                lines = plain;
            } else if (at >= 0) {
                lines.set(at, LOADER_PATH + String.join(",", paths));
            } else if (on) {
                int jarAt = lines.indexOf("-jar");
                if (jarAt < 0) throw new BaobabValidationException("runtime/launch.args is not in the form Baobab writes. Run baobab app enable on the server.");
                lines.set(jarAt, "-cp");
                lines.add(jarAt, LOADER_PATH + jar);
                lines.add(jarAt + 3, "org.springframework.boot.loader.launch.PropertiesLauncher");
            }
            replace(file, String.join("\n", lines) + "\n");
        } catch (IOException error) {
            throw new UncheckedIOException("Could not change " + file, error);
        }
    }

    private static int indexOf(List<String> lines) {
        for (int index = 0; index < lines.size(); index++) if (lines.get(index).startsWith(LOADER_PATH)) return index;
        return -1;
    }

    private static Path appJar(WorkspaceAppResourceLoader.ConfiguredAppModule app) throws IOException {
        Path lib = app.moduleDir().resolve("lib");
        String prefix = app.manifest().artifactId() + "-";
        try (var files = Files.list(lib)) {
            Optional<Path> found = files.filter(file -> {
                String name = file.getFileName().toString();
                return name.endsWith(".jar") && (name.equals(app.manifest().artifactId() + ".jar")
                        || (name.startsWith(prefix) && Character.isDigit(name.charAt(prefix.length()))));
            }).findFirst();
            return found.orElseThrow(() -> new BaobabValidationException("App " + app.manifest().appId() + " has no jar in " + lib + "."));
        }
    }

    private static void replace(Path file, String text) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, text);
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static String label(BaobabAppManifest manifest) {
        return manifest.appLabel() == null || manifest.appLabel().isBlank() ? manifest.appId() : manifest.appLabel();
    }
}
