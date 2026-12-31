package com.baobab.organization.directory;

import com.baobab.core.Baobab;
import com.baobab.core.utils.CommittedEffects;
import java.time.Duration;
import java.util.Map;

/**
 * Tells every server that organization data changed, so their kept copies are dropped at once rather than when they
 * expire. Sent after the change commits, and a burst (an import of thousands of rows) sends at most one a second.
 */
public final class OrganizationChanges {
    private OrganizationChanges() {
    }

    /** Sends {@code topic} to the other servers once the current change commits. */
    public static void tell(String topic) {
        CommittedEffects.run(() -> {
            try {
                if (!Baobab.siteEvents().sharedBetweenServers()) return;
                Baobab.coalesce(topic).atMostEvery(Duration.ofSeconds(1))
                        .run(() -> Baobab.siteEvents().publish(topic, Map.of()));
            } catch (RuntimeException unavailable) {
                // The other servers' copies expire on their own within a minute.
            }
        });
    }
}
