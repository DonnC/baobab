package com.baobab.core.metrics;

import com.baobab.core.document.SystemMetric;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/**
 * Copies this server's in-process metrics into SystemMetric documents so they can be read in Desk.
 * Each server publishes its own rows, keyed by instance; values count from that server's start.
 */
@Service
@Slf4j
public class SystemMetricService extends DocumentService<SystemMetric> {

    private final String instance = instanceName();
    private final Instant since = Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime());
    /** The count last written per metric row, so an unchanged metric costs no database read. */
    private final Map<String, Integer> written = new ConcurrentHashMap<>();
    @Value("${baobab.metrics.publish-enabled:true}")
    private boolean publishEnabled = true;

    public SystemMetricService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, SystemMetric.class);
    }

    @Scheduled(
            fixedDelayString = "${baobab.metrics.publish-interval:300000}",
            initialDelayString = "${baobab.metrics.publish-interval:300000}")
    public void publish() {
        if (!publishEnabled || metrics == null) {
            return;
        }
        try {
            TenantContext.runAs(TenantContext.system(null), () -> metrics.snapshot().forEach(this::publish));
        } catch (Exception exception) {
            log.warn("System metrics were not published: {}", exception.getMessage());
        }
    }

    private void publish(String key, MetricSnapshot snapshot) {
        if (key.contains(BaobabConstants.Resources.SYSTEM_METRIC)) {
            return; // Publishing would otherwise keep rewriting the metrics of its own saves.
        }
        String metricKey = UUID.nameUUIDFromBytes((instance + "|" + key).getBytes(StandardCharsets.UTF_8)).toString();
        if (Integer.valueOf(clamp(snapshot.count())).equals(written.get(metricKey))) {
            return;
        }
        SystemMetric row = getDocument(BaobabConstants.Resources.SYSTEM_METRIC, metricKey).orElseGet(() -> {
            SystemMetric created = new SystemMetric();
            created.setMetricKey(metricKey);
            created.setInstance(instance);
            int tagsStart = key.indexOf('{');
            created.setMetric(tagsStart < 0 ? key : key.substring(0, tagsStart));
            created.setTags(tagsStart < 0 ? null : key.substring(tagsStart + 1, key.length() - 1));
            return created;
        });
        if (row.getCount() != null && row.getCount() == clamp(snapshot.count())) {
            written.put(metricKey, row.getCount());
            return;
        }
        row.setCount(clamp(snapshot.count()));
        row.setAverageMs(snapshot.count() == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(snapshot.totalMillis()).divide(BigDecimal.valueOf(snapshot.count()), 2, RoundingMode.HALF_UP));
        row.setMaxMs(clamp(snapshot.maxMillis()));
        row.setSince(since);
        save(row);
        written.put(metricKey, row.getCount());
    }

    private static int clamp(long value) {
        return (int) Math.min(Integer.MAX_VALUE, value);
    }

    private static String instanceName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception exception) {
            return "local";
        }
    }

    /** Keyed rows are rewritten every interval; cached copies would show old numbers. */
    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
