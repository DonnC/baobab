package com.baobab.server.config;

import com.baobab.core.document.ExceptionLog;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.service.ExceptionLogService;
import com.baobab.core.utils.BaobabConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The same failure repeated is one entry with a count, against the real table. */
@SpringBootTest
@ActiveProfiles("test")
class ExceptionLogGroupingIntegrationTest {

    @Autowired private BaobabExceptionLogger logger;
    @Autowired private ExceptionLogService logs;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void repeatsOfOneFaultAddToOneEntry() {
        TenantContext.setCurrent(new TenantExecution(BaobabConstants.DEFAULT_TENANT, "tester", Set.of(), true));
        String title = "Grouping check " + UUID.randomUUID();

        for (int request = 1; request <= 3; request++) {
            logger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder(title)
                    .source("api")
                    .throwable(new IllegalStateException("record " + request + " failed"))
                    .requestContext("PUT", "/api/document/Task/TSK-" + request, null, null)
                    .caller("req-" + request, "10.0.0." + request, "test-agent")
                    .build());
        }

        List<ExceptionLog> entries = logs.getList(BaobabConstants.Resources.EXCEPTION_LOG,
                List.of(new FilterCriterion("title", SqlFilterOperator.EQ, title)), 10, 0);
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getOccurrences()).isEqualTo(3);
        assertThat(entries.get(0).getRequestId()).isEqualTo("req-3");
        assertThat(entries.get(0).getClientIp()).isEqualTo("10.0.0.3");
        assertThat(entries.get(0).getRootCause()).startsWith("java.lang.IllegalStateException");
    }
}
