package com.baobab.queue_notifications;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.ChannelMessage;
import com.baobab.core.notification.ChannelSettings;
import com.baobab.core.notification.DeliveryResult;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.queue_notifications.service.KafkaEmailChannel;
import com.baobab.queue_notifications.service.KafkaProducers;
import com.baobab.queue_notifications.service.KafkaSmsChannel;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KafkaNotificationChannelTest {
    private final List<Properties> opened = new ArrayList<>();
    private MockProducer<String, String> producer = new MockProducer<>(true, new StringSerializer(), new StringSerializer());
    private final KafkaProducers producers = new KafkaProducers() {
        @Override
        protected Producer<String, String> create(Properties connection) {
            opened.add(connection);
            return producer;
        }
    };

    @org.junit.jupiter.api.BeforeAll
    static void json() {
        new com.baobab.core.utils.BaobabJsonUtils(new ObjectMapper()); // as Baobab configures it at start
    }

    @Test
    void anSmsIsPublishedKeyedByDeliveryWithOneSharedProducer() throws Exception {
        KafkaSmsChannel channel = new KafkaSmsChannel(producers);
        ChannelSettings settings = settings(Map.of("bootstrap_servers", "broker:9092", "topic", "sms.outbound"), null);

        DeliveryResult result = channel.send(message("d-1", "+26377123"), settings);
        channel.send(message("d-2", "+26377456"), settings);

        assertThat(result.providerMessageId()).isEqualTo("sms.outbound/0/0");
        assertThat(opened).hasSize(1);
        assertThat(opened.get(0).getProperty("security.protocol")).isEqualTo("PLAINTEXT");
        assertThat(producer.history()).hasSize(2);
        assertThat(producer.history().get(0).key()).isEqualTo("d-1");
        Map<String, Object> value = new ObjectMapper().readValue(producer.history().get(0).value(),
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
        assertThat(value.get("to")).isEqualTo("+26377123");
        assertThat(value.get("channel_type")).isEqualTo("sms");
        assertThat(value.get("text")).isEqualTo("Your code is 4821");
        assertThat(value).doesNotContainKey("html");
    }

    @Test
    void credentialsUseSaslAndEmailCarriesHtml() throws Exception {
        KafkaEmailChannel channel = new KafkaEmailChannel(producers);
        channel.send(message("d-3", "ann@example.org"), settings(Map.of("bootstrap_servers", "broker:9093",
                "topic", "mail", "username", "baobab"), "pa\"ss"));

        assertThat(opened.get(0).getProperty("security.protocol")).isEqualTo("SASL_SSL");
        assertThat(opened.get(0).getProperty("sasl.jaas.config")).contains("username=\"baobab\"").contains("password=\"pa\\\"ss\"");
        assertThat(producer.history().get(0).value()).contains("\"html\":\"<p>Your code is <b>4821</b></p>\"");
        assertThatThrownBy(() -> channel.send(message("d-4", "ann@example.org"), settings(Map.of("bootstrap_servers", "b:1",
                "topic", "mail", "username", "baobab"), null)))
                .isInstanceOfSatisfying(BaobabNotificationException.class, error ->
                        assertThat(error.getReason()).isEqualTo(BaobabNotificationException.Reason.INVALID_SETTINGS));
    }

    @Test
    void aBrokerFailureIsRetryableButAnOversizedMessageIsNot() throws Exception {
        producer = new MockProducer<>(false, new StringSerializer(), new StringSerializer());
        KafkaSmsChannel channel = new KafkaSmsChannel(producers);
        ChannelSettings settings = settings(Map.of("bootstrap_servers", "broker:9092", "topic", "sms"), null);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> channel.send(message("d-5", "+1"), settings));
            fail(new org.apache.kafka.common.errors.NetworkException("broker down"));
            assertThatThrownBy(first::get).hasCauseInstanceOf(BaobabNotificationException.class)
                    .satisfies(error -> assertThat(((BaobabNotificationException) error.getCause()).getReason())
                            .isEqualTo(BaobabNotificationException.Reason.SEND_FAILED));

            var second = executor.submit(() -> channel.send(message("d-6", "+1"), settings));
            fail(new RecordTooLargeException("too big"));
            assertThatThrownBy(second::get).satisfies(error -> assertThat(((BaobabNotificationException) error.getCause()).getReason())
                    .isEqualTo(BaobabNotificationException.Reason.REJECTED));
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    /** Fails the pending send once the channel has made it. */
    private void fail(RuntimeException error) throws InterruptedException {
        for (int i = 0; i < 200 && !producer.errorNext(error); i++) Thread.sleep(10);
    }

    private static ChannelSettings settings(Map<String, Object> values, String secret) {
        return new ChannelSettings("Queue", values, secret);
    }

    private static ChannelMessage message(String delivery, String address) {
        return new ChannelMessage(delivery, "n-1", "default", "code.sent", new ResolvedRecipient(null, null, address, null),
                address, "Code", "<p>Your code is <b>4821</b></p>", "Your code is 4821", "/desk/app/Task/T-1",
                "Task", "T-1", "NORMAL", Map.of("attempt", 1));
    }
}
