package com.baobab.server.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.AppsTurnedOff;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.shared.TestSiteBus;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.ObjectProvider;

/** An app turned off stays loaded and is closed at once: its documents, its module and its code, even to the system. */
class AppSwitchboardTest {

    private final WorkspaceAppResourceLoader loader = mock(WorkspaceAppResourceLoader.class);
    private final BResourceRegistry registry = mock(BResourceRegistry.class);
    private final BaobabWorkspaceLocator locator = mock(BaobabWorkspaceLocator.class);

    @SuppressWarnings("unchecked")
    private final AppSwitchboard switchboard = new AppSwitchboard(loader, registry, mock(BaobabDB.class), locator,
            mock(ObjectProvider.class));

    @AfterEach
    void reset() {
        AppsTurnedOff.set(null);
    }

    private void apps(boolean loansOn) {
        when(locator.installedAppsStatePath()).thenReturn(Path.of("missing-installed-apps.json"));
        when(loader.configuredAppModules()).thenReturn(List.of(module("task", "com.example.task", true),
                module("loans", "com.example.loans", loansOn)));
        BResourceDefinition loan = mock(BResourceDefinition.class);
        when(loan.resourceName()).thenReturn("Loan");
        when(loan.module()).thenReturn("loans");
        BResourceDefinition task = mock(BResourceDefinition.class);
        when(task.resourceName()).thenReturn("Task");
        when(task.module()).thenReturn("task");
        when(registry.listAll()).thenReturn(List.of(loan, task));
    }

    private static WorkspaceAppResourceLoader.ConfiguredAppModule module(String id, String pkg, boolean on) {
        return new WorkspaceAppResourceLoader.ConfiguredAppModule(new InstalledAppEntry(id, "baobab-" + id, on, true, 10),
                new BaobabAppManifest(id, id, id.substring(0, 1).toUpperCase() + id.substring(1), pkg, "baobab-" + id,
                        "1.0", "1", List.of(), true, on, "Example", "An app"), Path.of("baobab-apps/baobab-" + id), List.of());
    }

    @Test
    void anAppOffAtStartIsClosedToEveryoneAndItsCodeIsKnown() {
        apps(false);
        switchboard.run(null);
        BaobabSecuritySnapshot system = new BaobabSecuritySnapshot("default", true, null, Map.of(), Map.of());

        assertThat(system.canAccessDocument("Loan", "read")).isFalse();
        assertThat(system.canAccessModule("loans")).isFalse();
        assertThat(system.canAccessDocument("Task", "read")).isTrue();
        assertThat(AppsTurnedOff.appOfCode("com.example.loans.hooks.LoanHooks")).contains("loans");
        assertThat(AppsTurnedOff.appOfCode("com.example.task.hooks.TaskHooks")).isEmpty();
        assertThat(AppsTurnedOff.refusal("loans")).isEqualTo("The Loans app is turned off.");
    }

    @Test
    void turningItOnOpensItAtOnceAndOffClosesItAgain() {
        apps(false);
        switchboard.run(null);
        switchboard.turned("loans", true);
        BaobabSecuritySnapshot system = new BaobabSecuritySnapshot("default", true, null, Map.of(), Map.of());
        assertThat(system.canAccessDocument("Loan", "read")).isTrue();
        assertThat(AppsTurnedOff.any()).isFalse();

        switchboard.turned("loans", false);
        assertThat(system.canAccessDocument("Loan", "read")).isFalse();
        assertThat(AppsTurnedOff.code(String.class)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSwitchOnAnotherServerAppliesHereAtOnceThroughSiteEvents() {
        apps(true);
        BaobabDB database = mock(BaobabDB.class);
        BResourceDefinition installedApp = mock(BResourceDefinition.class);
        when(registry.find(BaobabConstants.Resources.INSTALLED_APP)).thenReturn(Optional.of(installedApp));
        when(database.getProjectedList(ArgumentMatchers.eq(installedApp), ArgumentMatchers.anyList(),
                ArgumentMatchers.any(), ArgumentMatchers.anyList(), ArgumentMatchers.anyInt(),
                ArgumentMatchers.anyInt()))
                .thenReturn(List.of(Map.of("name", "task", "enabled", 1), Map.of("name", "loans", "enabled", 0)));
        AppSwitchboard here = new AppSwitchboard(loader, registry, database, locator, mock(ObjectProvider.class));
        here.run(null);
        assertThat(AppsTurnedOff.any()).isFalse();

        TestSiteBus bus = new TestSiteBus();
        BaobabSiteEvents there = bus.server();
        BaobabSiteEvents mine = bus.server();
        mine.subscribe(AppSwitchboard.TOPIC, here::switchedElsewhere);
        switchboard.announce("loans", there);   // the other server turned Loans off and recorded it

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(AppsTurnedOff::any);
        assertThat(AppsTurnedOff.refusal("loans")).isEqualTo("The Loans app is turned off.");
    }

    @Test
    void genericDocumentRoutesNameTheirType() {
        assertThat(TurnedOffAppGuard.documentType("/api/document/Loan")).isEqualTo("Loan");
        assertThat(TurnedOffAppGuard.documentType("/api/document/Loan%20Product/LP-1")).isEqualTo("Loan Product");
        assertThat(TurnedOffAppGuard.documentType("/api/core/document/Loan/schema")).isEqualTo("Loan");
        assertThat(TurnedOffAppGuard.documentType("/api/system/apps")).isNull();
        assertThat(TurnedOffAppGuard.documentType("/api/document/")).isNull();
    }
}
