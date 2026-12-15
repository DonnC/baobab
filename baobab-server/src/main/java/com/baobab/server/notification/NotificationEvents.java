package com.baobab.server.notification;

import com.baobab.core.notification.NotificationEvent;
import com.baobab.core.notification.SystemEvents;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** The events apps and the framework declare, each with default wording that Notification Templates can replace. */
@Component
public class NotificationEvents {

    private final Map<String, NotificationEvent> events = new TreeMap<>();

    public NotificationEvents(org.springframework.beans.factory.ObjectProvider<NotificationEvent> declared) {
        register(NotificationEvent.of(SystemEvents.JOB_FAILED, "Background job failed").about("BackgroundJob")
                .describe("Sent to the person who started a background job when it fails.")
                .subject("{{ data.label }} failed")
                .body("<p>{{ data.label }} failed: {{ data.error }}</p>"));
        register(NotificationEvent.of(SystemEvents.IMPORT_FINISHED, "Import finished")
                .describe("Sent to the person who started an import when it finishes.")
                .subject("Import of {{ data.document_type }} {{ data.outcome }}")
                .body("<p>{{ data.imported }} of {{ data.total }} rows imported.</p>"));
        register(NotificationEvent.of(SystemEvents.PASSWORD_CHANGED, "Password changed").about("User")
                .describe("Sent to a person when their password changes, so they notice a change they did not make.")
                .subject("Your password was changed")
                .body("<p>The password for {{ data.email }} was changed {{ data.how }}. If this was not you, contact your administrator.</p>")
                .text("The password for {{ data.email }} was changed {{ data.how }}. If this was not you, contact your administrator.")
                .asMandatory());
        register(NotificationEvent.of(SystemEvents.RECORD_SHARED, "Record shared with you").channels("system", "email")
                .describe("Sent to the people a record is shared with. Not sent when a share is changed or removed.")
                .subject("{{ data.shared_by }} shared {{ data.record }} with you")
                .body("<p>{{ data.shared_by }} shared the {{ data.document_type }} {{ data.record }} with you. You can {{ data.can }} it.</p>"));
        register(NotificationEvent.of(SystemEvents.MENTIONED, "Someone mentioned you").channels("system", "email")
                .describe("Sent to the people a comment mentions, when they can open the record.")
                .subject("{{ data.mentioned_by }} mentioned you on {{ data.record }}")
                .body("<p>{{ data.text }}</p>"));
        declared.orderedStream().forEach(this::register);
    }

    private void register(NotificationEvent event) {
        events.put(event.name(), event);
    }

    public Optional<NotificationEvent> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(events.get(name));
    }

    public List<NotificationEvent> all() {
        return List.copyOf(events.values());
    }
}
