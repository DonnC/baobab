package com.baobab.server.config;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.RawSqlMode;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.ExceptionLogService;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@Slf4j
public class ExceptionLogRetentionWorker {

    private static final int BATCH_SIZE = 500;

    private final ExceptionLogService exceptionLogService;
    private final BaobabExceptionLogProperties properties;
    private final BaobabDB baobabDB;
    private final BResourceRegistry resourceRegistry;

    public ExceptionLogRetentionWorker(
            ExceptionLogService exceptionLogService,
            BaobabExceptionLogProperties properties,
            BaobabDB baobabDB,
            BResourceRegistry resourceRegistry) {
        this.exceptionLogService = exceptionLogService;
        this.properties = properties;
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
    }

    @Scheduled(
            fixedDelayString = "${baobab.exceptions.cleanup-interval-ms:86400000}",
            initialDelayString = "${baobab.exceptions.cleanup-interval-ms:86400000}")
    public void purgeExpiredLogs() {
        TenantExecution previous = TenantContext.current().orElse(null);
        try {
            int purged = purgeOlderThan(LocalDateTime.now().minusDays(Math.max(1, properties.getRetentionDays())));
            if (purged > 0) {
                log.info("Purged {} expired exception log record(s) older than {} day(s)", purged, properties.getRetentionDays());
            }
        } catch (Exception exception) {
            log.warn("Exception log retention cleanup skipped: {}", exception.getMessage());
        } finally {
            if (previous != null) {
                TenantContext.setCurrent(previous);
            } else {
                TenantContext.clear();
            }
        }
    }

    /** Entries belong to their tenants, so the expired rows are found across all of them and deleted in each. */
    int purgeOlderThan(LocalDateTime cutoff) {
        BResourceDefinition definition = resourceRegistry.getRequired(BaobabConstants.Resources.EXCEPTION_LOG);
        List<FilterCriterion> expired = List.of(
                new FilterCriterion(BaobabConstants.FIELD_CREATED_AT, SqlFilterOperator.LT, cutoff));
        int purged = 0;
        while (true) {
            List<Map<String, Object>> batch = baobabDB.getRawList(definition, expired, BATCH_SIZE, 0, RawSqlMode.PRIVILEGED);
            int deleted = 0;
            for (Map<String, Object> row : batch) {
                TenantContext.setCurrent(new TenantExecution(
                        String.valueOf(row.get(BaobabConstants.FIELD_TENANT_ID)),
                        BaobabConstants.DEFAULT_ACTOR,
                        Set.of(),
                        true));
                var entry = exceptionLogService.getDocument(
                        BaobabConstants.Resources.EXCEPTION_LOG, String.valueOf(row.get(BaobabConstants.FIELD_NAME)));
                if (entry.isPresent()) {
                    exceptionLogService.delete(entry.get());
                    deleted++;
                }
            }
            purged += deleted;
            // A short or unproductive batch means nothing more can be removed this round.
            if (batch.size() < BATCH_SIZE || deleted == 0) {
                return purged;
            }
        }
    }
}
