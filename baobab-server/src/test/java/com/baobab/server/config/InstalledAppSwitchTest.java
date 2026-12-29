package com.baobab.server.config;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.InstalledAppsState;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.utils.BaobabJsonUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Turning apps off and on: the state file, a server folder's launch arguments, dependants, who may, and the record. */
class InstalledAppSwitchTest {
    @TempDir Path root;
    private final WorkspaceAppResourceLoader loader = mock(WorkspaceAppResourceLoader.class);
    private final InstalledAppStatePersistenceBootstrapper records = mock(InstalledAppStatePersistenceBootstrapper.class);
    private final BaobabSecurityService security = mock(BaobabSecurityService.class);
    private InstalledAppSwitch apps;

    @BeforeEach
    void workspace() throws Exception {
        BaobabWorkspaceLocator locator = mock(BaobabWorkspaceLocator.class);
        when(locator.workspaceRoot()).thenReturn(root);
        when(locator.installedAppsStatePath()).thenReturn(root.resolve(".baobab/installed-apps.json"));
        when(security.currentSnapshot()).thenReturn(new BaobabSecuritySnapshot("default", true, null, Map.of(), Map.of()));
        Files.createDirectories(root.resolve(".baobab"));
        state(true, true);
        for (String artifact : List.of("baobab-task", "baobab-loans")) {
            Files.createDirectories(root.resolve("baobab-apps/" + artifact + "/lib"));
            Files.writeString(root.resolve("baobab-apps/" + artifact + "/lib/" + artifact + "-1.0.jar"), "");
        }
        apps = new InstalledAppSwitch(locator, loader, records, security);
        modules(true, true, List.of());
    }

    private void state(boolean task, boolean loans) throws Exception {
        Files.writeString(root.resolve(".baobab/installed-apps.json"), BaobabJsonUtils.toPrettyJson(new InstalledAppsState(1, List.of(
                new InstalledAppEntry("task", "baobab-task", task, true, 10), new InstalledAppEntry("loans", "baobab-loans", loans, true, 20)))));
    }

    private void modules(boolean task, boolean loans, List<String> loansNeeds) {
        when(loader.configuredAppModules()).thenReturn(List.of(
                module("task", "baobab-task", task, List.of()), module("loans", "baobab-loans", loans, loansNeeds)));
    }

    private WorkspaceAppResourceLoader.ConfiguredAppModule module(String id, String artifact, boolean on, List<String> needs) {
        return new WorkspaceAppResourceLoader.ConfiguredAppModule(new InstalledAppEntry(id, artifact, on, true, 10),
                new BaobabAppManifest(id, id, id.substring(0, 1).toUpperCase() + id.substring(1), "com.example", artifact, "1.0", "1",
                        needs, true, on, "Example", "An app"), root.resolve("baobab-apps/" + artifact), List.of());
    }

    private InstalledAppsState read() throws Exception {
        return BaobabJsonUtils.fromJson(Files.readString(root.resolve(".baobab/installed-apps.json")), InstalledAppsState.class);
    }

    @Test
    void turningAnAppOffChangesTheStateAndRecordsItOnce() throws Exception {
        var change = apps.disable("loans");
        assertThat(change.changed()).isTrue();
        assertThat(change.enabled()).isFalse();
        assertThat(change.message()).isEqualTo("Loans is turned off. Restart Baobab to finish.");
        assertThat(read().apps()).filteredOn(entry -> entry.appId().equals("loans")).singleElement()
                .satisfies(entry -> assertThat(entry.enabled()).isFalse());
        assertThat(read().apps()).filteredOn(entry -> entry.appId().equals("task")).singleElement()
                .satisfies(entry -> assertThat(entry.enabled()).isTrue());
        verify(records).record(argThat(app -> app.manifest().appId().equals("loans") && !app.entry().enabled()), eq("running-server"));

        modules(true, false, List.of());
        assertThat(apps.disable("loans").changed()).isFalse();
    }

    @Test
    void anAppOthersNeedStaysOnAndOneStaysOffUntilWhatItNeedsIsOn() throws Exception {
        modules(true, true, List.of("task"));
        assertThatThrownBy(() -> apps.disable("task")).isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("Other apps need Task").hasMessageContaining("loans");
        assertThat(read().apps()).allMatch(InstalledAppEntry::enabled);

        state(false, false);
        modules(false, false, List.of("task"));
        assertThatThrownBy(() -> apps.enable("loans")).isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("Turn on the apps Loans needs first");
        verify(records, never()).record(argThat(app -> true), eq("running-server"));
    }

    @Test
    void onAServerFolderTheNextStartLeavesTheJarOutAndPutsItBack() throws Exception {
        Path args = root.resolve("runtime/launch.args");
        Files.createDirectories(args.getParent());
        Files.write(args, List.of("-Dbaobab.bootstrap.workspaceRoot=.",
                "-Dloader.path=baobab-apps/baobab-task/lib/baobab-task-1.0.jar,baobab-apps/baobab-loans/lib/baobab-loans-1.0.jar,baobab-apps/baobab-loans/lib/extra-2.0.jar",
                "-cp", "baobab-server/server.jar", "org.springframework.boot.loader.launch.PropertiesLauncher", "--baobab.runtime.desk-path=desk/browser"));
        apps.disable("loans");
        assertThat(Files.readAllLines(args)).contains("-Dloader.path=baobab-apps/baobab-task/lib/baobab-task-1.0.jar,baobab-apps/baobab-loans/lib/extra-2.0.jar");

        modules(true, false, List.of());
        apps.disable("task");
        assertThat(Files.readAllLines(args)).contains("-Dloader.path=baobab-apps/baobab-loans/lib/extra-2.0.jar");

        Files.write(args, List.of("-Dbaobab.bootstrap.workspaceRoot=.", "-jar", "baobab-server/server.jar", "--baobab.runtime.desk-path=desk/browser"));
        modules(false, false, List.of());
        apps.enable("task");
        assertThat(Files.readAllLines(args)).containsExactly("-Dbaobab.bootstrap.workspaceRoot=.",
                "-Dloader.path=baobab-apps/baobab-task/lib/baobab-task-1.0.jar", "-cp", "baobab-server/server.jar",
                "org.springframework.boot.loader.launch.PropertiesLauncher", "--baobab.runtime.desk-path=desk/browser");
    }

    @Test
    void onlyAMainWorkspaceSystemManagerMayTurnAppsOff() {
        BaobabSecuritySnapshot clerk = mock(BaobabSecuritySnapshot.class);
        when(clerk.systemMode()).thenReturn(false);
        when(clerk.roles()).thenReturn(List.of("Task User"));
        when(security.currentSnapshot()).thenReturn(clerk);
        assertThatThrownBy(() -> apps.disable("loans")).isInstanceOf(BaobabPermissionDeniedException.class)
                .hasMessageContaining("System Manager of the main workspace");
    }
}
