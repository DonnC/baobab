package com.baobab.queue_notifications.service;

import com.baobab.core.notification.NotificationAddress;
import org.springframework.stereotype.Component;

/** SMS handed to a Kafka topic. Choose provider {@code kafka} on an sms Notification Channel. */
@Component
public class KafkaSmsChannel extends KafkaNotificationChannel {
    public KafkaSmsChannel(KafkaProducers producers) { super(producers); }

    @Override public String typeLabel() { return "SMS"; }
    @Override public String type() { return "sms"; }
    @Override public NotificationAddress address() { return NotificationAddress.PHONE; }
}
