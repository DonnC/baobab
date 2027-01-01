package com.example.playwrightdemo;

import com.baobab.core.automation.*;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.security.*;
import com.baobab.rpa.WorkflowIdentity;
import com.example.playwrightdemo.automation.BotConfiguration;
import com.example.playwrightdemo.steps.*;
import java.time.OffsetDateTime;
import java.util.function.Consumer;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.*;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowTest {
    @Test void manifestIsAcceptedByTheHost() throws Exception {
        try (var stream = getClass().getResourceAsStream("/baobab-app.json")) {
            var manifest = JsonMapper.builderWithJackson2Defaults().build().readValue(stream, BaobabAppManifest.class);
            assertEquals("java-rpa-playwright", manifest.appId());
            assertFalse(manifest.installed());
            assertFalse(manifest.enabled());
        }
    }

    private static AutomationStepContext context(Map<String, Object> input, Map<String, Object> checkpoint,
                                                  Consumer<Map<String, Object>> writer) {
        return new AutomationStepContext(input, checkpoint, Map.of(), "run:visit", null, () -> {}, writer);
    }

    @Test void routesShareBrowserOnlyAcrossLoginAndInspect() {
        var definition = new BotConfiguration().workflow();
        assertEquals(definition.nodes().get("login").resource(), definition.nodes().get("inspect").resource());
        assertNull(definition.nodes().get("review").resource());
        assertNull(definition.nodes().get("recovery").resource());
    }

    @Test void reviewIsDurableAndBounded() {
        var step = new ReviewStep(Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC), WorkflowIdentity.forApp(BotConfiguration.class));
        Map<String, Object> checkpoint = new HashMap<>();
        var first = step.execute(context(Map.of("reviewSeconds", 5), Map.of(), checkpoint::putAll));
        assertEquals("2026-01-01T00:00:05Z", first.wakeAt());
        assertEquals("REVIEWED", step.execute(context(Map.of(), checkpoint, x -> {})).code());
        assertEquals("none", step.execute(context(Map.of("reviewSeconds", 301), Map.of(), x -> {})).effect());
    }

    @Test void uncertaintyRequiresReconciliation() {
        var step = new RecoveryStep(WorkflowIdentity.forApp(BotConfiguration.class));
        Map<String, Object> checkpoint = new HashMap<>();
        assertEquals("unknown", step.execute(context(Map.of(), Map.of(), checkpoint::putAll)).effect());
        assertEquals(false, checkpoint.get("externalWrites"));
        assertEquals("VERIFIED", step.execute(context(Map.of("simulateUncertain", false), Map.of(), x -> {})).code());
    }

    @Test void scheduleSkipsOverlapAndRetainsCursorAcrossRestart() {
        var config = new BotConfiguration();
        var mapper = JsonMapper.builderWithJackson2Defaults().build();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", ""));
        var store = new JdbcAutomationStore(jdbc, mapper);
        var at = Instant.parse("2026-01-01T00:00:00Z");
        var engine = new AutomationEngine(store, mapper, Clock.fixed(at, ZoneOffset.UTC));
        var schedule = new AutomationSchedule("example", "example", "worker", config.workflow(), at, 3600,
            AutomationSchedule.Overlap.SKIP, AutomationSchedule.CatchUp.LATEST);
        new AutomationSchedules(store, engine, List.of(schedule), Clock.fixed(at, ZoneOffset.UTC)).tick();
        assertEquals(1, store.list("example", 10, 0).size());
        new AutomationSchedules(store, engine, List.of(schedule), Clock.fixed(at.plusSeconds(7201), ZoneOffset.UTC)).tick();
        assertEquals(1, store.list("example", 10, 0).size());
        assertEquals("SKIP", jdbc.queryForObject("SELECT outcome FROM baobab_automation_schedule WHERE name='example'", String.class));
        assertEquals(at.plusSeconds(10800), jdbc.queryForObject("SELECT next_at FROM baobab_automation_schedule WHERE name='example'", OffsetDateTime.class).toInstant());
    }

    @Test
    @EnabledIfSystemProperty(named = "baobab.liveBrowserTest", matches = "true")
    void liveNativeEngineReusesSessionAndReleasesBeforeWait() {
        var config = new BotConfiguration();
        var mapper = JsonMapper.builderWithJackson2Defaults().build();
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        var store = new JdbcAutomationStore(new JdbcTemplate(data), mapper);
        var engine = new AutomationEngine(store, mapper, Clock.systemUTC());
        var executor = new NativeAutomationExecutor(engine,
            List.of(config.login(), config.inspect(), config.review(), config.recovery()), List.of(config.browser()));
        TenantContext.runAs(new TenantExecution("example", "example-worker", Set.of(), false), () -> {
            var run = engine.submit(config.workflow(), "live-test", Map.of("reviewSeconds", 5, "simulateUncertain", false));
            var signedIn = executor.execute(run.id);
            assertEquals("inspect", signedIn.node);
            var inspected = executor.execute(run.id);
            assertEquals("review", inspected.node);
            assertNull(inspected.resource);
            assertEquals(inspected.outputs.get("login").get("sessionId"), inspected.outputs.get("inspect").get("sessionId"));
            assertEquals(AutomationRun.State.WAITING, executor.execute(run.id).state);
            assertEquals(AutomationRun.State.PAUSED, engine.control(run.id, AutomationRun.Control.PAUSE).state);
            // Restart the engine from the same durable store, without carrying browser objects.
            var restarted = new AutomationEngine(store, mapper, Clock.offset(Clock.systemUTC(), Duration.ofSeconds(10)));
            assertEquals(AutomationRun.State.PAUSED, restarted.get(run.id).state);
            restarted.control(run.id, AutomationRun.Control.RUN);
            restarted.wake(run.id);
            var afterRestart = new NativeAutomationExecutor(restarted,
                List.of(config.login(), config.inspect(), config.review(), config.recovery()), List.of(config.browser()));
            assertEquals("recovery", afterRestart.execute(run.id).node);
            assertEquals(AutomationRun.State.COMPLETED, afterRestart.execute(run.id).state);
        });
    }
}
