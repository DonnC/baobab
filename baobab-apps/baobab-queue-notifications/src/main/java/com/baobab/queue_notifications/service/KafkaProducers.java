package com.baobab.queue_notifications.service;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One producer per broker connection, shared by every delivery and closed when Baobab stops. Producers are thread-safe
 * and slow to create, so a channel never opens one per message.
 */
@Component
public class KafkaProducers implements DisposableBean {
    private final Map<Properties, Producer<String, String>> producers = new ConcurrentHashMap<>();

    public Producer<String, String> get(Properties connection) {
        return producers.computeIfAbsent(connection, this::create);
    }

    /** Opens a producer; tests replace it with Kafka's {@code MockProducer}. */
    protected Producer<String, String> create(Properties connection) {
        return new KafkaProducer<>(connection, new StringSerializer(), new StringSerializer());
    }

    @Override
    public void destroy() {
        producers.values().forEach(Producer::close);
        producers.clear();
    }
}
