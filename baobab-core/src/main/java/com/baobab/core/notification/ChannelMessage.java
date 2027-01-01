package com.baobab.core.notification;

import java.util.Map;

/**
 * One rendered message for one recipient on one channel. {@code deliveryId} is stable across attempts, so a receiver
 * that may see a message twice (webhooks, queues) can drop the repeat.
 */
public record ChannelMessage(
        String deliveryId,
        String notification,
        String tenant,
        String event,
        ResolvedRecipient recipient,
        String address,
        String subject,
        String body,
        String text,
        String actionUrl,
        String referenceType,
        String referenceName,
        String priority,
        Map<String, Object> data,
        java.util.List<ChannelAttachment> attachments) {
    public ChannelMessage {
        data = data == null ? Map.of() : data;
        attachments = attachments == null ? java.util.List.of() : java.util.List.copyOf(attachments);
    }

    /** A message without files. */
    public ChannelMessage(String deliveryId, String notification, String tenant, String event, ResolvedRecipient recipient,
            String address, String subject, String body, String text, String actionUrl, String referenceType,
            String referenceName, String priority, Map<String, Object> data) {
        this(deliveryId, notification, tenant, event, recipient, address, subject, body, text, actionUrl, referenceType,
                referenceName, priority, data, java.util.List.of());
    }
}
