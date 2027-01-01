package com.baobab.core.notification;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything one notification needs, as {@link NotificationBuilder} collects it.
 *
 * @param event       a named event such as {@code task.assigned}, or null for a direct notification
 * @param channels    channel types, such as {@code system} (Desk) and {@code email}; empty means {@code system}
 * @param via         one Notification Channel by name, instead of the default channel of each type
 * @param subject     subject or title; may use {@code {{ doc.field }}}, {@code {{ data.key }}} and {@code {{ recipient.full_name }}}
 * @param body        HTML body, rendered the same way with values HTML-escaped
 * @param text        plain-text body for SMS and other text channels; derived from the body when empty
 * @param dedupeKey   a repeat with the same key within {@code dedupeWindow} is recorded as suppressed and not sent
 * @param source      where it came from: {@code code}, {@code rest} or {@code desk}
 * @param sendAt      when to send; null sends as soon as the change commits
 * @param template    a Notification Template by name, used instead of the event's template
 * @param mandatory   sent even to people who muted the event or channel
 */
public record NotificationRequest(
        String event,
        List<String> channels,
        String via,
        List<Recipient> recipients,
        String subject,
        String body,
        String text,
        String actionUrl,
        String referenceType,
        String referenceName,
        Map<String, Object> data,
        NotificationPriority priority,
        String dedupeKey,
        Duration dedupeWindow,
        String source,
        Instant sendAt,
        String template,
        boolean mandatory,
        boolean printoutAsWorkspace) {

    /** As below, with the printout (if any) printed as each recipient may see the record. */
    public NotificationRequest(String event, List<String> channels, String via, List<Recipient> recipients, String subject,
                               String body, String text, String actionUrl, String referenceType, String referenceName,
                               Map<String, Object> data, NotificationPriority priority, String dedupeKey, Duration dedupeWindow,
                               String source, Instant sendAt, String template, boolean mandatory) {
        this(event, channels, via, recipients, subject, body, text, actionUrl, referenceType, referenceName, data, priority,
                dedupeKey, dedupeWindow, source, sendAt, template, mandatory, false);
    }

    public NotificationRequest {
        channels = channels == null ? List.of() : List.copyOf(channels);
        recipients = recipients == null ? List.of() : List.copyOf(recipients);
        data = data == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(data));
        priority = priority == null ? NotificationPriority.NORMAL : priority;
        dedupeWindow = dedupeWindow == null ? Duration.ofHours(1) : dedupeWindow;
        source = source == null || source.isBlank() ? "code" : source;
    }
}
