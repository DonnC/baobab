package com.baobab.core.metrics;

public record MetricSnapshot(long count, long totalMillis, long maxMillis) {
}
