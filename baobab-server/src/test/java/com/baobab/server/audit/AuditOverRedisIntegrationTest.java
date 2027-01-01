package com.baobab.server.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.baobab.core.Baobab;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.stream.StreamEvent;
import com.baobab.server.BaobabServerApplication;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * With Redis, audit events travel on the baobab.audit stream and any server writes them, once each. Needs a throwaway
 * Redis: {@code BAOBAB_REDIS_TEST_URL=redis://127.0.0.1:56379}.
 */
@EnabledIfEnvironmentVariable(named = "BAOBAB_REDIS_TEST_URL", matches = "redis.*")
@SpringBootTest(classes = BaobabServerApplication.class)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AuditOverRedisIntegrationTest {
    private static final String PREFIX = "test-" + UUID.randomUUID();
    private static final TenantExecution ADMIN = new TenantExecution("default", BaobabSecurityService.ADMIN_EMAIL,
            Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true);

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry properties) {
        properties.add("baobab.redis.enabled", () -> "true");
        properties.add("baobab.redis.url", () -> System.getenv("BAOBAB_REDIS_TEST_URL"));
        properties.add("baobab.redis.key-prefix", () -> PREFIX);
    }

    @Autowired AuditRecorder recorder;
    @Autowired JdbcTemplate jdbc;
    @Autowired BaobabDB db;
    @Autowired BaobabExceptionLogger exceptions;

    private int rows(String id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("AuditEvent") + " WHERE id = ?", Integer.class, UUID.fromString(id));
    }

    @Test
    void eventsGoOnTheStreamAndAreWrittenOnce() throws Exception {
        String id = TenantContext.callAs(ADMIN, () -> recorder.record(AuditEventRequest.builder()
                .action("test.streamed").referenceType("Role").referenceId("r-1").httpStatus(201).build()));
        List<StreamEvent> carried = TenantContext.callAs(ADMIN, () -> {
            List<StreamEvent> all = new ArrayList<>();
            String after = null;
            do {
                var page = Baobab.streams().named(AuditRecorder.STREAM).read(after, 1_000);
                all.addAll(page.events());
                after = page.next();
            } while (after != null && all.size() < 100_000);
            return all;
        });
        assertThat(carried).anySatisfy(event -> assertThat(event.data().get("id")).isEqualTo(id));

        long deadline = System.currentTimeMillis() + 15_000;
        while (rows(id) == 0 && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertThat(rows(id)).as("written by the stream's reader").isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap("SELECT action, http_status, occurred_at, actor FROM " + db.table("AuditEvent") + " WHERE id = ?", UUID.fromString(id));
        assertThat(row.get("action")).isEqualTo("test.streamed");
        assertThat(((Number) row.get("http_status")).intValue()).isEqualTo(201);
        assertThat(row.get("occurred_at")).isNotNull();
        assertThat(row.get("actor")).isEqualTo(BaobabSecurityService.ADMIN_EMAIL);

        // Read again after a server stopped before acknowledging it: still one row.
        StreamEvent again = carried.stream().filter(event -> id.equals(event.data().get("id"))).findFirst().orElseThrow();
        TenantContext.runAs(TenantContext.system("default"), () -> recorder.writeFromStream(
                new StreamEvent(again.id(), again.stream(), again.workspace(), again.data(), Instant.now())));
        assertThat(rows(id)).isEqualTo(1);
    }

    @Test
    void failuresGoOnTheirStreamAndAreWrittenAsThePersonTheyHappenedTo() throws Exception {
        String title = "Streamed failure " + UUID.randomUUID();
        TenantContext.runAs(ADMIN, () -> exceptions.logAsync(BaobabExceptionLogger.ExceptionLogCommand
                .builder(title).source("test").throwable(new IllegalStateException("broken on purpose")).build()));
        String table = db.table("ExceptionLog");
        long deadline = System.currentTimeMillis() + 15_000;
        while (jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE title = ?", Integer.class, title) == 0
                && System.currentTimeMillis() < deadline) Thread.sleep(100);
        Map<String, Object> row = jdbc.queryForMap("SELECT created_by FROM " + table + " WHERE title = ?", title);
        assertThat(row.get("created_by")).as("written as the person it happened to").isEqualTo(BaobabSecurityService.ADMIN_EMAIL);
    }
}
