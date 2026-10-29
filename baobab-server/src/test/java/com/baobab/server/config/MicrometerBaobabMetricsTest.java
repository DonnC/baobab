package com.baobab.server.config;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerBaobabMetricsTest {

    @Test
    void shouldPublishTimersAndCountersToTheMeterRegistry() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MicrometerBaobabMetrics metrics = new MicrometerBaobabMetrics(registry);

        metrics.recordTimer("baobab.document.save", 12, Map.of("documentType", "Task"));
        metrics.recordTimer("baobab.document.save", 8, Map.of("documentType", "Task"));
        metrics.incrementCounter("baobab.hook.failure", Map.of("resource", "Task"));

        var timer = registry.get("baobab.document.save").tag("documentType", "Task").timer();
        assertThat(timer.count()).isEqualTo(2);
        assertThat(timer.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(20);
        assertThat(registry.get("baobab.hook.failure").tag("resource", "Task").counter().count()).isEqualTo(1);
        assertThat(metrics.snapshot()).hasSize(2);
    }
}
