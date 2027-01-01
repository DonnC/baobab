package com.baobab.server.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.baobab.server.auth.BaobabSessionProperties;
import com.baobab.server.config.BaobabExceptionLogProperties;
import com.baobab.server.shared.TestSiteBus;
import com.baobab.core.siteevent.BaobabSiteEvents;
import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class WorkspaceSettingsTest {

    @Test
    void savingOnOneServerDropsTheOthersCopyAtOnce() {
        TestSiteBus bus = new TestSiteBus();
        WorkspaceSettings here = server(bus);
        WorkspaceSettings there = server(bus);
        here.of("alpha");
        there.of("alpha");
        there.of("beta");

        here.saved("alpha");   // outside a transaction it counts as committed

        assertThat(here.keeps("alpha")).isFalse();
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !there.keeps("alpha"));
        assertThat(there.keeps("beta")).as("other workspaces stay").isTrue();
    }

    private static WorkspaceSettings server(TestSiteBus bus) {
        WorkspaceSettings settings = new WorkspaceSettings(new MockEnvironment(), mock(BaobabSessionProperties.class),
                new BaobabExceptionLogProperties(), 7, 30, 30, 90, 14);
        BaobabSiteEvents events = bus.server();
        settings.siteEvents(events);
        events.subscribe(WorkspaceSettings.TOPIC, settings::savedElsewhere);
        return settings;
    }
}
