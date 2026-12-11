package com.baobab.core.notification;

import java.util.List;

/** The result of {@link NotificationBuilder#sendNow()}: the notification's status and each delivery's. */
public record NotificationOutcome(String notification, String status, List<Delivery> deliveries) {
    public record Delivery(String name, String channelType, String recipient, String address, String status, String error) {
    }
}
