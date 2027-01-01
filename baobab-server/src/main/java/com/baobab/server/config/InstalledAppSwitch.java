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
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.beans.factory.annotation.Autowired;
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
 * Turns installed apps off and on while Baobab runs. Every installed app stays loaded; the change applies at once on
 * this server through {@link AppSwitchboard} and within its refresh interval on the others, which read the Installed
 * App record. {@code .baobab/installed-apps.json} is updated too, so a start finds the app as it was left, and an
 * event records who changed it.
 */
@Service
public class InstalledAppSwitch implements BaobabApps {

    private final BaobabWorkspaceLocator workspace;
    private final WorkspaceAppResourceLoader apps;
    private final InstalledAppStatePersistenceBootstrapper records;
    private final BaobabSecurityService security;
    private final AppSwitchboard switchboard;
    private BaobabSiteEvents siteEvents;

    public InstalledAppSwitch(BaobabWorkspaceLocator workspace, WorkspaceAppResourceLoader apps,
                              InstalledAppStatePersistenceBootstrapper records, BaobabSecurityService security,
                              AppSwitchboard switchboard) {
        this.workspace = workspace;
        this.apps = apps;
        this.records = records;
        this.security = security;
        this.switchboard = switchboard;
    }

    @Autowired(required = false)
    void siteEvents(BaobabSiteEvents siteEvents) {
        this.siteEvents = siteEvents;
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
        switchboard.turned(app.manifest().appId(), on);
        InstalledAppEntry entry = app.entry();
        records.record(new WorkspaceAppResourceLoader.ConfiguredAppModule(new InstalledAppEntry(entry.appId(), entry.artifactId(), on,
                entry.installed(), entry.installOrder(), entry.sampleData()), app.manifest(), app.moduleDir(), app.changelogFiles()),
                BaobabConstants.InstalledAppEvents.SOURCE_RUNNING_SERVER);
        switchboard.announce(app.manifest().appId(), siteEvents);
        return new Change(app.manifest().appId(), on, true, label + " is turned " + (on ? "on." : "off."));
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

    private static void replace(Path file, String text) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, text);
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static String label(BaobabAppManifest manifest) {
        return manifest.appLabel() == null || manifest.appLabel().isBlank() ? manifest.appId() : manifest.appLabel();
    }
}
