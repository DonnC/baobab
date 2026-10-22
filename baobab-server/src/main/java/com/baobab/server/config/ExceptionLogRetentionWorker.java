package com.baobab.server.config;

import com.baobab.core.document.ExceptionLog;
import com.baobab.core.persistence.FilterCriterion;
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
import java.util.Set;

@Component
@Slf4j
public class ExceptionLogRetentionWorker {

    private final ExceptionLogService exceptionLogService;
    private final BaobabExceptionLogProperties properties;

    public ExceptionLogRetentionWorker(
            ExceptionLogService exceptionLogService,
            BaobabExceptionLogProperties properties) {
        this.exceptionLogService = exceptionLogService;
        this.properties = properties;
    }

    @Scheduled(
            fixedDelayString = "${baobab.exceptions.cleanup-interval-ms:86400000}",
            initialDelayString = "${baobab.exceptions.cleanup-interval-ms:86400000}")
    public void purgeExpiredLogs() {
        TenantExecution previous = TenantContext.current().orElse(null);
        TenantContext.setCurrent(new TenantExecution(
                BaobabConstants.DEFAULT_TENANT,
                BaobabConstants.DEFAULT_ACTOR,
                Set.of(),
                true));
        try {
            LocalDateTime cutoff = LocalDateTime.now().minusDays(Math.max(1, properties.getRetentionDays()));
            List<ExceptionLog> expired = exceptionLogService.getList(
                    BaobabConstants.Resources.EXCEPTION_LOG,
                    List.of(new FilterCriterion(BaobabConstants.FIELD_CREATED_AT, SqlFilterOperator.LT, cutoff)),
                    500,
                    0);
            if (expired.isEmpty()) {
                return;
            }
            expired.forEach(exceptionLogService::delete);
            log.info("Purged {} expired exception log record(s) older than {} day(s)", expired.size(), properties.getRetentionDays());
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
}
