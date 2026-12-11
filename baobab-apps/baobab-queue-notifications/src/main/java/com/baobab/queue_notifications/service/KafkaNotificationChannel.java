package com.baobab.queue_notifications.service;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.BaobabNotificationChannel;
import com.baobab.core.notification.ChannelMessage;
import com.baobab.core.notification.ChannelSettings;
import com.baobab.core.notification.DeliveryResult;
import com.baobab.core.utils.BaobabJsonUtils;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Publishes each delivery to a Kafka topic for another service to send, such as an SMS or email service your
 * organisation already runs. Baobab keeps the log, retries and status; the consumer does the sending.
 *
 * <p>Settings: {@code bootstrap_servers} and {@code topic} (required), {@code username} for SASL/PLAIN with the
 * Secret as its password, {@code security_protocol} (default {@code SASL_SSL} with a username, else {@code PLAINTEXT}).
 *
 * <p>The record key is the delivery id, stable across attempts, so a consumer can drop a repeat. The value is JSON:
 * {@code delivery_id, notification, tenant, event, channel_type, to, subject, text, html, link, document_type,
 * document, priority, data}.
 */
public abstract class KafkaNotificationChannel implements BaobabNotificationChannel {
    private static final long SEND_TIMEOUT_SECONDS = 15;

    private final KafkaProducers producers;

    protected KafkaNotificationChannel(KafkaProducers producers) {
        this.producers = producers;
    }

    @Override public String provider() { return "kafka"; }
    @Override public String label() { return "Kafka"; }
    @Override public String settingsExample() {
        Map<String, Object> example = new LinkedHashMap<>();
        example.put("bootstrap_servers", "localhost:9092");
        example.put("topic", type() + "-outbox");
        return BaobabJsonUtils.toPrettyJson(example);
    }

    @Override
    public DeliveryResult send(ChannelMessage message, ChannelSettings settings) throws Exception {
        String topic = settings.required("topic");
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, message.deliveryId(), BaobabJsonUtils.toJson(payload(message)));
        try {
            RecordMetadata sent = producers.get(connection(settings)).send(record).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return DeliveryResult.sent(sent.topic() + "/" + sent.partition() + "/" + sent.offset());
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause() == null ? failed : failed.getCause();
            boolean never = cause instanceof RecordTooLargeException || cause instanceof SerializationException;
            throw new BaobabNotificationException(never ? BaobabNotificationException.Reason.REJECTED
                    : BaobabNotificationException.Reason.SEND_FAILED, "Kafka: " + cause.getMessage(), cause);
        } catch (TimeoutException slow) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.SEND_FAILED,
                    "Kafka did not confirm within " + SEND_TIMEOUT_SECONDS + " seconds.", slow);
        }
    }

    private Map<String, Object> payload(ChannelMessage message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("delivery_id", message.deliveryId());
        payload.put("notification", message.notification());
        payload.put("tenant", message.tenant());
        payload.put("event", message.event());
        payload.put("channel_type", type());
        payload.put("to", message.address());
        payload.put("subject", message.subject());
        payload.put("text", message.text());
        if (html()) payload.put("html", message.body());
        payload.put("link", message.actionUrl());
        payload.put("document_type", message.referenceType());
        payload.put("document", message.referenceName());
        payload.put("priority", message.priority());
        payload.put("data", message.data());
        return payload;
    }

    static Properties connection(ChannelSettings settings) {
        Properties connection = new Properties();
        connection.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, settings.required("bootstrap_servers"));
        connection.put(ProducerConfig.ACKS_CONFIG, "all");
        connection.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        connection.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, "10000");
        connection.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "14000");
        connection.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "5000");
        connection.put(ProducerConfig.CLIENT_ID_CONFIG, settings.text("client_id", "baobab-notifications"));
        String username = settings.text("username");
        if (username != null && !username.isBlank()) {
            String password = settings.secret();
            if (password == null || password.isBlank())
                throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS, "A username needs the Secret as its password.");
            connection.put("security.protocol", settings.text("security_protocol", "SASL_SSL"));
            connection.put("sasl.mechanism", "PLAIN");
            connection.put("sasl.jaas.config", "org.apache.kafka.common.security.plain.PlainLoginModule required username=\""
                    + quoted(username) + "\" password=\"" + quoted(password) + "\";");
        } else {
            connection.put("security.protocol", settings.text("security_protocol", "PLAINTEXT"));
        }
        return connection;
    }

    private static String quoted(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
