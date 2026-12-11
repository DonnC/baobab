package com.baobab.queue_notifications.service;

import com.baobab.core.notification.NotificationAddress;
import org.springframework.stereotype.Component;

/** Email handed to a Kafka topic, with its HTML body. Choose provider {@code kafka} on an email Notification Channel. */
@Component
public class KafkaEmailChannel extends KafkaNotificationChannel {
    public KafkaEmailChannel(KafkaProducers producers) { super(producers); }

    @Override public String type() { return "email"; }
    @Override public NotificationAddress address() { return NotificationAddress.EMAIL; }
    @Override public boolean html() { return true; }
}
