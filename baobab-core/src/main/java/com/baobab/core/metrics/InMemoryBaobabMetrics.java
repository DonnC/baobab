package com.baobab.core.metrics;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class InMemoryBaobabMetrics implements BaobabMetrics {

    private final Map<String, MutableMetricSnapshot> metrics = new ConcurrentHashMap<>();

    @Override
    public void incrementCounter(String name, Map<String, String> tags) {
        metrics.computeIfAbsent(metricKey(name, tags), ignored -> new MutableMetricSnapshot())
                .count()
                .incrementAndGet();
    }

    @Override
    public void recordTimer(String name, long millis, Map<String, String> tags) {
        MutableMetricSnapshot snapshot = metrics.computeIfAbsent(metricKey(name, tags), ignored -> new MutableMetricSnapshot());
        snapshot.count().incrementAndGet();
        snapshot.totalMillis().addAndGet(millis);
        snapshot.maxMillis().accumulateAndGet(millis, Math::max);
    }

    @Override
    public Map<String, MetricSnapshot> snapshot() {
        Map<String, MetricSnapshot> values = new LinkedHashMap<>();
        metrics.forEach((key, snapshot) -> values.put(
                key,
                new MetricSnapshot(
                        snapshot.count().get(),
                        snapshot.totalMillis().get(),
                        snapshot.maxMillis().get())));
        return values;
    }

    private String metricKey(String name, Map<String, String> tags) {
        if (tags == null || tags.isEmpty()) {
            return name;
        }
        return name + new TreeMap<>(tags);
    }

    private record MutableMetricSnapshot(AtomicLong count, AtomicLong totalMillis, AtomicLong maxMillis) {
        private MutableMetricSnapshot() {
            this(new AtomicLong(), new AtomicLong(), new AtomicLong());
        }
    }
}
