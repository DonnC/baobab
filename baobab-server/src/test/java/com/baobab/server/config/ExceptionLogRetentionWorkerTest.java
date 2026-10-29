package com.baobab.server.config;

import com.baobab.core.document.ExceptionLog;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.ExceptionLogService;
import com.baobab.core.utils.BaobabConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class ExceptionLogRetentionWorkerTest {

    @Autowired
    private ExceptionLogRetentionWorker worker;

    @Autowired
    private ExceptionLogService exceptionLogService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void logIn(String tenant, String title, Instant createdAt) {
        TenantContext.setCurrent(new TenantExecution(tenant, "tester", Set.of(), true));
        ExceptionLog entry = new ExceptionLog();
        entry.setTitle(title);
        entry.setLevel("ERROR");
        entry.setSource("test");
        entry.setMessage(title);
        entry.setCreatedAt(createdAt);
        exceptionLogService.insert(BaobabConstants.Resources.EXCEPTION_LOG, entry);
    }

    @Test
    void shouldPurgeExpiredEntriesOfEveryTenantAndKeepRecentOnes() {
        jdbcTemplate.execute("DELETE FROM tabExceptionLog");
        Instant old = Instant.now().minus(30, ChronoUnit.DAYS);
        logIn("tenant-alpha", "old alpha", old);
        logIn("tenant-beta", "old beta", old);
        logIn("tenant-beta", "recent beta", Instant.now());

        int purged = worker.purgeOlderThan(LocalDateTime.now().minusDays(14));

        assertThat(purged).isEqualTo(2);
        assertThat(jdbcTemplate.queryForList("SELECT title FROM tabExceptionLog", String.class))
                .containsExactly("recent beta");
    }
}
