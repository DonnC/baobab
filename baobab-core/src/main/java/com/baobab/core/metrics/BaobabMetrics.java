package com.baobab.core.metrics;

import java.util.Map;

public interface BaobabMetrics {

    void incrementCounter(String name, Map<String, String> tags);

    void recordTimer(String name, long millis, Map<String, String> tags);

    Map<String, MetricSnapshot> snapshot();
}
