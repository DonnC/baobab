package com.baobab.core.notification;

import java.util.Map;

/**
 * Sends notifications of one channel type through one provider: SMTP email, a signed webhook, an SMS gateway, a
 * message queue. Register it as a Spring bean. A Notification Channel record selects it by type and provider and
 * holds its settings, so one workspace can have several accounts of the same type.
 *
 * <p>Throw {@link com.baobab.core.exception.BaobabNotificationException} with a non-retryable reason when a later
 * attempt cannot succeed; any other exception is retried with backoff. Sends run on notification workers after the
 * sender's transaction commits, never on the request.
 */
public interface BaobabNotificationChannel {
    /** The channel type, such as {@code email}, {@code phone} or your own. */
    String type();

    /** The provider within the type, such as {@code smtp} or {@code twilio}. */
    String provider();

    /** What the channel sends to; {@link NotificationAddress#NONE} sends once per notification. */
    NotificationAddress address();

    /** The channel type's name in Desk, such as {@code Phone}; the type with a capital first letter by default. */
    default String typeLabel() {
        String type = type();
        return type == null || type.isEmpty() ? "" : Character.toUpperCase(type.charAt(0)) + type.substring(1);
    }

    /** The provider's name in Desk, such as {@code SMTP}; the provider id by default. */
    default String label() { return provider(); }

    /**
     * Example settings JSON for a Notification Channel record of this provider. Desk shows it as the Settings
     * placeholder, so it should list the keys {@link #send} reads.
     */
    default String settingsExample() { return "{}"; }

    /** Whether the channel shows HTML; otherwise it receives the plain-text body. */
    default boolean html() { return false; }

    DeliveryResult send(ChannelMessage message, ChannelSettings settings) throws Exception;

    /** Checks the settings, for Send test in Desk. The default sends a short message to {@code to}. */
    default DeliveryResult test(ChannelSettings settings, String to) throws Exception {
        ResolvedRecipient recipient = switch (address()) {
            case EMAIL -> ResolvedRecipient.ofEmail(to);
            case PHONE -> ResolvedRecipient.ofPhone(to);
            default -> new ResolvedRecipient(to, null, null, null);
        };
        return send(new ChannelMessage("test", "test", null, "baobab.test", recipient, to,
                "Test notification", "<p>This is a test from Baobab.</p>", "This is a test from Baobab.",
                null, null, null, "normal", Map.of()), settings);
    }

    /** True when the channel can send files with a message, such as email. Others get the message and its link. */
    default boolean attachments() { return false; }
}
