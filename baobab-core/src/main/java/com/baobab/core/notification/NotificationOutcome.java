package com.baobab.core.notification;

import java.util.List;

/**
 * The result of {@link NotificationBuilder#sendNow()} or {@code outcome(name)}: the notification's status, its
 * deliveries, how many deliveries there are in all ({@code total}), and how many people are still to be written
 * ({@code waiting}), for a large audience that carries on in the background. {@code deliveries} lists the first
 * 1,000; {@code total} counts every one.
 */
public record NotificationOutcome(String notification, String status, List<Delivery> deliveries, long total, long waiting) {
    public record Delivery(String name, String channelType, String recipient, String address, String status, String error) {
    }

    public NotificationOutcome(String notification, String status, List<Delivery> deliveries) {
        this(notification, status, deliveries, deliveries == null ? 0 : deliveries.size(), 0);
    }
}
