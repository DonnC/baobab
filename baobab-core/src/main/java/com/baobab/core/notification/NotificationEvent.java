package com.baobab.core.notification;

import java.util.List;

/**
 * A named event an app can notify about, such as {@code task.assigned}, with its default subject and body. Declare
 * one as a Spring bean; administrators see it in Desk and can replace its wording with a Notification Template.
 *
 * <pre>{@code
 * @Bean
 * NotificationEvent taskAssigned() {
 *     return NotificationEvent.of("task.assigned", "Task assigned").about("Task")
 *             .subject("New task: {{ doc.subject }}")
 *             .body("<p>{{ recipient.full_name }}, {{ doc.subject }} is yours.</p>");
 * }
 * }</pre>
 *
 * @param documentType the document type it is about, or null
 * @param channels     channel types used when the sender names none; empty means in-app
 * @param mandatory    people cannot mute it, such as a security alert
 */
public record NotificationEvent(String name, String label, String description, String documentType,
                                List<String> channels, String subject, String body, String text, boolean mandatory) {
    public NotificationEvent {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("A notification event needs a name.");
        name = name.trim();
        label = label == null || label.isBlank() ? name : label.trim();
        channels = channels == null ? List.of() : List.copyOf(channels);
    }

    public static NotificationEvent of(String name, String label) {
        return new NotificationEvent(name, label, null, null, List.of(), null, null, null, false);
    }

    public NotificationEvent describe(String value) {
        return new NotificationEvent(name, label, value, documentType, channels, subject, body, text, mandatory);
    }

    public NotificationEvent about(String value) {
        return new NotificationEvent(name, label, description, value, channels, subject, body, text, mandatory);
    }

    public NotificationEvent channels(String... types) {
        return new NotificationEvent(name, label, description, documentType, List.of(types), subject, body, text, mandatory);
    }

    public NotificationEvent subject(String value) {
        return new NotificationEvent(name, label, description, documentType, channels, value, body, text, mandatory);
    }

    public NotificationEvent body(String value) {
        return new NotificationEvent(name, label, description, documentType, channels, subject, value, text, mandatory);
    }

    public NotificationEvent text(String value) {
        return new NotificationEvent(name, label, description, documentType, channels, subject, body, value, mandatory);
    }

    /** People cannot mute this event. */
    public NotificationEvent asMandatory() {
        return new NotificationEvent(name, label, description, documentType, channels, subject, body, text, true);
    }
}
