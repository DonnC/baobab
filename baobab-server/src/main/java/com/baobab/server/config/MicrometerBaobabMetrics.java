package com.baobab.server.config;

import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.metrics.InMemoryBaobabMetrics;
import com.baobab.core.metrics.MetricSnapshot;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;

import java.time.Duration;
import java.util.Map;

/**
 * Publishes framework timings and counters to Spring's meter registry, so they appear
 * under /actuator/metrics and in any registry an operator adds, such as Prometheus.
 */
public class MicrometerBaobabMetrics implements BaobabMetrics {

    private final MeterRegistry registry;
    private final InMemoryBaobabMetrics local = new InMemoryBaobabMetrics();

    public MicrometerBaobabMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void incrementCounter(String name, Map<String, String> tags) {
        local.incrementCounter(name, tags);
        registry.counter(name, tags(tags)).increment();
    }

    @Override
    public void recordTimer(String name, long millis, Map<String, String> tags) {
        local.recordTimer(name, millis, tags);
        registry.timer(name, tags(tags)).record(Duration.ofMillis(millis));
    }

    @Override
    public Map<String, MetricSnapshot> snapshot() {
        return local.snapshot();
    }

    private static Tags tags(Map<String, String> tags) {
        Tags result = Tags.empty();
        if (tags != null) {
            for (Map.Entry<String, String> tag : tags.entrySet()) {
                result = result.and(tag.getKey(), tag.getValue() == null ? "" : tag.getValue());
            }
        }
        return result;
    }
}
