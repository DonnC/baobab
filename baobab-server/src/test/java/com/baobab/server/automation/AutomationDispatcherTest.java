package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.security.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.MDC;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class AutomationDispatcherTest {
    @Test void automaticallyDiscoversWorkCompletesNativeVisitsAndDeliversWithoutSystemEscalation() throws Exception {
        var mapper = JsonMapper.builderWithJackson2Defaults().build();
        var store = new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "")), mapper);
        var engine = new AutomationEngine(store, mapper, Clock.systemUTC());
        var delivered = new CountDownLatch(1); var calls = new AtomicInteger();
        var sessionThread = new AtomicReference<Thread>();
        var released = new AtomicInteger();
        var provider = new AutomationResourceProvider() {
            public String key() { return "thread-affine-session"; }
            public Object acquire() { sessionThread.set(Thread.currentThread()); return new Object(); }
            public void ensureValid(Object resource) { assertThat(Thread.currentThread()).isSameAs(sessionThread.get()); }
            public void release(Object resource) { assertThat(Thread.currentThread()).isSameAs(sessionThread.get()); released.incrementAndGet(); }
        };
        var step = new AutomationStep() {
            public String implementation() { return "native@1"; }
            public StepResult execute(AutomationStepContext ctx) {
                assertThat(TenantContext.requireCurrent().systemMode()).isFalse();
                assertThat(MDC.get("tenant")).isEqualTo("tenant-a");
                assertThat(MDC.get("actor")).isEqualTo("submitter");
                calls.incrementAndGet();
                if (!ctx.outputs().containsKey("work")) return StepResult.completed("NEXT", Map.of("phase", "first"));
                return new StepResult("completed", "DONE", Map.of(), null, null, "confirmed", Map.of(), List.of(new DeliveryIntent("notify", "test", Map.of())));
            }
        };
        var destination = new AutomationDelivery() { public String destination() { return "test"; } public void deliver(String id, Map<String, Object> payload) { delivered.countDown(); } };
        TenantContext.setCurrent(new TenantExecution("tenant-a", "submitter", Set.of(), false));
        try {
            var run = engine.submit(new AutomationDefinition("dispatch", "1", "work", Map.of(
                "work", new AutomationDefinition.Node("native@1", Map.of("NEXT", "finish"), provider.key()),
                "finish", new AutomationDefinition.Node("native@1", Map.of("DONE", "done"), provider.key())), Set.of("done")), "one", Map.of());
            try (var dispatcher = new AutomationDispatcher(store, engine, new NativeAutomationExecutor(engine, List.of(step), List.of(provider)), List.of(destination), 4)) {
                var allowed = new AtomicBoolean(false);
                dispatcher.executionAllowed(allowed::get);
                dispatcher.tick();
                assertThat(engine.get(run.id).attempts).isEmpty();
                allowed.set(true);
                dispatcher.start(100);
                assertThat(delivered.await(10, TimeUnit.SECONDS)).isTrue();
            }
            assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.COMPLETED);
            assertThat(engine.get(run.id).deliveries.get(0).state()).isEqualTo("DELIVERED");
            assertThat(calls.get()).isEqualTo(2);
            assertThat(released.get()).isOne();
        } finally { TenantContext.clear(); }
    }
    @Test void restartScannerRecoversExpiredAssignmentWithoutBlindlyReplayingBusinessCode() throws Exception {
        var mapper = JsonMapper.builderWithJackson2Defaults().build();
        var store = new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "")), mapper);
        var time = Instant.parse("2026-11-29T10:00:00Z");
        var first = new AutomationEngine(store, mapper, Clock.fixed(time, ZoneOffset.UTC));
        TenantContext.setCurrent(new TenantExecution("tenant-a", "submitter", Set.of(), false));
        try {
            var run = first.submit(new AutomationDefinition("recover", "1", "work", Map.of("work", new AutomationDefinition.Node("lost@1", Map.of("DONE", "done"))), Set.of("done")), "one", Map.of());
            first.claim(run.id, "old", "lost-process", "lost@1", 1);
            var restarted = new AutomationEngine(store, mapper, Clock.fixed(time.plusSeconds(2), ZoneOffset.UTC));
            try (var dispatcher = new AutomationDispatcher(store, restarted, new NativeAutomationExecutor(restarted, List.of(), List.of()), List.of(), 1)) {
                dispatcher.tick();
                for (int i = 0; i < 100 && restarted.get(run.id).state != AutomationRun.State.RECONCILING; i++) Thread.sleep(20);
                assertThat(restarted.get(run.id).state).isEqualTo(AutomationRun.State.RECONCILING);
                assertThat(restarted.get(run.id).attempts).hasSize(1);
            }
        } finally { TenantContext.clear(); }
    }
}
