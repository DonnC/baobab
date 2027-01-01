package com.baobab.server.notification;

import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The sweep's page query has a value for every placeholder, on every page, with and without paced channels. */
class NotificationSweepQueryTest {

    private static final Timestamp AT = Timestamp.from(Instant.parse("2026-12-28T10:00:00Z"));

    @Test
    void everyPageBindsAValueForEachPlaceholder() {
        List<NotificationDispatcher.Paced> paced = List.of(new NotificationDispatcher.Paced("default", "Sms"),
                new NotificationDispatcher.Paced("north", "Sms"));
        for (List<NotificationDispatcher.Paced> channels : List.of(List.<NotificationDispatcher.Paced>of(), paced)) {
            for (String after : new String[] {null, "delivery-200"}) {
                var query = NotificationDispatcher.dueQuery("tabNotificationDelivery", AT, channels, after, after == null ? null : AT, 200);
                long placeholders = query.sql().chars().filter(c -> c == '?').count();
                assertThat(query.args()).as(query.sql()).hasSize((int) placeholders);
                // A later page still leaves the paced channels to their lanes.
                if (!channels.isEmpty()) assertThat(query.sql()).contains("NOT ((tenant_id = ? AND channel = ?) OR (tenant_id = ? AND channel = ?))");
                if (after != null) assertThat(query.sql()).contains("name > ?");
            }
        }
    }
}
