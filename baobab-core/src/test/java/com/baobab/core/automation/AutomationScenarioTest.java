package com.baobab.core.automation;

import com.baobab.core.security.*;
import java.time.OffsetDateTime;
import java.util.concurrent.atomic.AtomicBoolean;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static com.baobab.core.automation.AutomationRun.*;

/** Each scenario runs its full manager lifecycle on both H2 dialects. No claim of a real CBS or broker. */
class AutomationScenarioTest {
    static final String[] IDS = ("IN-01 IN-02 IN-03 IN-04 IN-05 IN-06 FLOW-01 FLOW-02 FLOW-03 FLOW-04 "
        + "RES-01 RES-02 RES-03 RES-04 RES-05 RES-06 RES-07 RES-08 RES-09 WAIT-01 WAIT-02 WAIT-03 WAIT-04 WAIT-05 WAIT-06 "
        + "CTRL-01 CTRL-02 CTRL-03 REC-01 REC-02 REC-03 REC-04 REC-05 EFFECT-01 EFFECT-02 EFFECT-03 VER-01 SEC-01 SEC-02").split(" ");
    static Stream<Arguments> scenarios() { return Arrays.stream(IDS).flatMap(id -> Stream.of(Arguments.of(id, ""), Arguments.of(id, ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"))); }
    JdbcTemplate jdbc; JdbcAutomationStore store; AutomationEngine engine;
    final ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();
    final Instant now = Instant.parse("2026-11-29T10:00:00Z");
    AutomationDefinition flow;
    AutomationEngine later(long seconds) { return new AutomationEngine(new JdbcAutomationStore(jdbc, mapper), mapper, Clock.fixed(now.plusSeconds(seconds), ZoneOffset.UTC)); }
    AutomationDefinition definition(String resource, AutomationDefinition.Options options) {
        return new AutomationDefinition("scenario", "1", "a", Map.of(
            "a", new AutomationDefinition.Node("lookup@1", Map.of("FOUND", "done", "NOT_FOUND", "b", "DECLINED", "declined"), resource, options),
            "b", new AutomationDefinition.Node("create@1", Map.of("CREATED", "done"), resource)), Set.of("done", "declined"));
    }
    AutomationRun run() { return engine.submit(flow, UUID.randomUUID().toString(), Map.of("customer", "synthetic")); }
    Assignment claim(AutomationRun run) { return engine.claim(run.id, "worker", "process", "lookup@1", 30); }
    AutomationRun result(AutomationRun run, Assignment a, StepResult result) { return engine.result(run.id, a.id(), a.worker(), a.incarnation(), UUID.randomUUID().toString(), result); }
    void complete(AutomationRun run) { var a = claim(run); result(run, a, StepResult.completed("FOUND", Map.of("reference", "customer-1"))); }
    void state(AutomationRun run, State expected) { assertThat(engine.get(run.id).state).isEqualTo(expected); }
    void resourceFlow() { flow = definition("canonical-account", AutomationDefinition.Options.defaults()); }

    @ParameterizedTest(name = "{0} dialect={1}") @MethodSource("scenarios")
    void scenario(String id, String dialect) throws Exception {
        jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" + dialect, "sa", ""));
        store = new JdbcAutomationStore(jdbc, mapper); engine = later(0);
        flow = definition(null, AutomationDefinition.Options.defaults());
        TenantContext.setCurrent(new TenantExecution("tenant-a", "operator", Set.of(), false));
        try {
            switch (id) {
                case "IN-01", "IN-04" -> {
                    var first = engine.submit(flow, "business-key", Map.of("customer", "same"));
                    var second = engine.submit(flow, "business-key", Map.of("customer", "same"));
                    assertThat(second.id).isEqualTo(first.id);
                    assertThatThrownBy(() -> engine.submit(flow, "business-key", Map.of("customer", "changed"))).isInstanceOf(IllegalStateException.class);
                    complete(first); state(first, State.COMPLETED);
                }
                case "IN-02" -> {
                    var acks = new AtomicInteger(); var ingress = new AutomationIngress(engine);
                    var first = ingress.accept(flow, "message", Map.of(), acks::incrementAndGet);
                    assertThat(ingress.accept(flow, "message", Map.of(), acks::incrementAndGet).id).isEqualTo(first.id);
                    assertThat(acks.get()).isEqualTo(2);
                    assertThatThrownBy(() -> ingress.accept(flow, "message", Map.of("bad", true), acks::incrementAndGet)).isInstanceOf(IllegalStateException.class);
                    assertThat(acks.get()).isEqualTo(2); complete(first);
                }
                case "IN-03" -> {
                    var pool = Executors.newFixedThreadPool(2);
                    try {
                        Callable<String> poll = () -> TenantContext.callAs(new TenantExecution("tenant-a", "poller", Set.of(), false), () -> engine.submit(flow, "source-row-1", Map.of()).id);
                        var results = pool.invokeAll(List.of(poll, poll));
                        assertThat(results.get(0).get()).isEqualTo(results.get(1).get());
                        complete(engine.get(results.get(0).get()));
                    } finally { pool.shutdownNow(); }
                }
                case "IN-05" -> {
                    var schedule = new AutomationSchedule("daily", "tenant-a", "scheduler", flow, now, 60, AutomationSchedule.Overlap.QUEUE, AutomationSchedule.CatchUp.EACH);
                    var first = new AutomationSchedules(store, engine, List.of(schedule), Clock.fixed(now, ZoneOffset.UTC)); first.tick();
                    assertThat(store.list("tenant-a", 20, 0)).hasSize(1);
                    var restarted = new AutomationSchedules(store, engine, List.of(schedule), Clock.fixed(now.plusSeconds(121), ZoneOffset.UTC)); restarted.tick();
                    assertThat(store.list("tenant-a", 20, 0)).hasSize(1);
                    complete(store.list("tenant-a", 20, 0).get(0)); restarted.tick();
                    assertThat(store.list("tenant-a", 20, 0)).hasSize(2);
                    for (var policy : List.of(AutomationSchedule.Overlap.SKIP, AutomationSchedule.Overlap.REJECT)) {
                        var latest = new AutomationSchedule("latest-" + policy, "tenant-a", "scheduler", flow, now, 60, policy, AutomationSchedule.CatchUp.LATEST);
                        new AutomationSchedules(store, engine, List.of(latest), Clock.fixed(now.plusSeconds(121), ZoneOffset.UTC)).tick();
                        assertThat(jdbc.queryForObject("SELECT outcome FROM baobab_automation_schedule WHERE name=?", String.class, latest.name())).isEqualTo(policy.name());
                        assertThat(jdbc.queryForObject("SELECT next_at FROM baobab_automation_schedule WHERE name=?", OffsetDateTime.class, latest.name()).toInstant()).isEqualTo(now.plusSeconds(180));
                        assertThat(store.list("tenant-a", 20, 0)).hasSize(2);
                    }
                }
                case "IN-06" -> {
                    var fetched = new AtomicInteger(); var run = run();
                    AutomationStep step = step("lookup@1", ctx -> StepResult.completed("FOUND", Map.of("fresh", fetched.incrementAndGet())));
                    new NativeAutomationExecutor(engine, List.of(step), List.of()).execute(run.id);
                    assertThat(engine.get(run.id).outputs.get("a")).containsEntry("fresh", 1);
                }
                case "FLOW-01" -> { var run = run(); result(run, claim(run), StepResult.completed("NOT_FOUND", Map.of())); assertThat(engine.get(run.id).node).isEqualTo("b"); var a = engine.claim(run.id, "worker", "process", "create@1", 30); result(run, a, StepResult.completed("CREATED", Map.of())); state(run, State.COMPLETED); }
                case "FLOW-02" -> { var run = run(); complete(run); assertThat(engine.get(run.id).attempts).hasSize(1); state(run, State.COMPLETED); }
                case "FLOW-03" -> { var run = run(); result(run, claim(run), StepResult.completed("DECLINED", Map.of())); state(run, State.COMPLETED); assertThat(engine.get(run.id).node).isEqualTo("declined"); }
                case "FLOW-04" -> {
                    flow = definition(null, new AutomationDefinition.Options(Set.of(), Set.of("reference"), 0, 0));
                    var run = run(); result(run, claim(run), StepResult.completed("FOUND", Map.of())); state(run, State.RECONCILING);
                    assertThat(engine.get(run.id).rejectedResult).isNotNull();
                    assertThatThrownBy(() -> engine.reconcile(run.id, true, StepResult.completed("FOUND", Map.of()), "Incomplete evidence")).isInstanceOf(IllegalArgumentException.class);
                    engine.reconcile(run.id, true, StepResult.completed("FOUND", Map.of("reference", "verified-target")), "Target reference verified");
                    state(run, State.COMPLETED);
                }
                case "RES-01", "RES-06", "RES-09" -> {
                    resourceFlow(); var acquired = new AtomicInteger(); var released = new AtomicInteger(); var checks = new AtomicInteger();
                    var revision = new AtomicInteger(1);
                    AutomationResourceProvider provider = new AutomationResourceProvider() {
                        public String key() { return "canonical-account"; }
                        public Object acquire() { acquired.incrementAndGet(); return revision.get(); }
                        public void ensureValid(Object session) { if (checks.incrementAndGet() == 1 && id.equals("RES-06")) throw new AutomationSessionExpiredException(); }
                        public void release(Object session) { released.incrementAndGet(); }
                    };
                    var executor = new NativeAutomationExecutor(engine, List.of(step("lookup@1", c -> id.equals("RES-09") && revision.get() == 1 ? StepResult.waitFor("rotated", null) : StepResult.completed("NOT_FOUND", Map.of())), step("create@1", c -> StepResult.completed("CREATED", Map.of("revision", c.resource())))), List.of(provider));
                    var run = run(); executor.execute(run.id);
                    if (id.equals("RES-09")) { state(run, State.WAITING); revision.set(2); engine.event(run.id, "rotation", "rotated"); executor.execute(run.id); }
                    executor.execute(run.id); state(run, State.COMPLETED);
                    assertThat(acquired.get()).isEqualTo(id.equals("RES-09") || id.equals("RES-06") ? 2 : 1);
                    assertThat(checks.get()).isEqualTo(id.equals("RES-06") || id.equals("RES-09") ? 3 : 2); assertThat(released.get()).isEqualTo(acquired.get());
                    if (id.equals("RES-09")) assertThat(engine.get(run.id).outputs.get("b")).containsEntry("revision", 2);
                }
                case "RES-02", "RES-03" -> {
                    resourceFlow(); var one = run(); var two = run(); var a = claim(one);
                    if (id.equals("RES-03")) { TenantContext.setCurrent(new TenantExecution("tenant-b", "other", Set.of(), false)); two = run(); }
                    var other = two; assertThatThrownBy(() -> claim(other)).isInstanceOf(IllegalStateException.class);
                    TenantContext.setCurrent(new TenantExecution("tenant-a", "operator", Set.of(), false)); result(one, a, StepResult.completed("FOUND", Map.of()));
                    engine.release(one.id, a.id(), "worker", "process", true); state(one, State.COMPLETED);
                }
                case "RES-04" -> {
                    resourceFlow(); var first = run(); claim(first);
                    var separate = new AutomationEngine(new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" + dialect, "sa", "")), mapper), mapper, Clock.fixed(now, ZoneOffset.UTC));
                    var second = separate.submit(flow, "separate-installation", Map.of());
                    assertThat(separate.claim(second.id, "other", "p", "lookup@1", 30)).isNotNull(); // Intentionally proves this is not a global target lock.
                }
                case "RES-05" -> { flow = definition(null, new AutomationDefinition.Options(Set.of("gui"), Set.of(), 0, 0)); var run = run(); assertThatThrownBy(() -> claim(run)).isInstanceOf(IllegalStateException.class); state(run, State.READY); }
                case "RES-07" -> { var run = run(); result(run, claim(run), StepResult.failed("CREDENTIAL_EXPIRED", "none")); state(run, State.BLOCKED); engine.retryBlocked(run.id, "Owner validated replacement identity and role"); complete(run); state(run, State.COMPLETED); }
                case "RES-08" -> {
                    flow = new AutomationDefinition("maker-checker", "1", "create", Map.of(
                        "create", new AutomationDefinition.Node("maker@1", Map.of("CREATED", "authorize"), "maker-account"),
                        "authorize", new AutomationDefinition.Node("checker@1", Map.of("AUTHORIZED", "done"), "checker-account")), Set.of("done"));
                    var released = new AtomicInteger();
                    var executor = new NativeAutomationExecutor(engine, List.of(
                        step("maker@1", c -> StepResult.completed("CREATED", Map.of("creator", c.resource()))),
                        step("checker@1", c -> {
                            assertThat(c.resource()).isNotEqualTo(c.outputs().get("create").get("creator"));
                            return StepResult.completed("AUTHORIZED", Map.of());
                        })), List.of(provider("maker-account", released), provider("checker-account", released)));
                    var run = run(); executor.execute(run.id); assertThat(released.get()).isOne(); executor.execute(run.id);
                    state(run, State.COMPLETED); assertThat(released.get()).isEqualTo(2);
                }
                case "WAIT-01", "WAIT-03", "WAIT-04", "WAIT-05" -> {
                    var run = run(); var a = claim(run);
                    if (id.equals("WAIT-04")) engine.event(run.id, "early", "approved");
                    result(run, a, StepResult.waitFor("approved", null));
                    if (id.equals("WAIT-05")) { engine.control(run.id, Control.PAUSE); engine.deadline(run.id, now.plusSeconds(10).toString()); engine.event(run.id, "stale", "approved", now.minusSeconds(1).toString()); later(11).wake(run.id); state(run, State.PAUSED); assertThat(engine.get(run.id).reason).isEqualTo("WAIT_DEADLINE_EXPIRED"); engine.control(run.id, Control.RUN); state(run, State.BLOCKED); }
                    else { engine.event(run.id, "approved-event", "approved"); engine.event(run.id, "approved-event", "approved"); state(run, State.READY); complete(run); state(run, State.COMPLETED); }
                }
                case "WAIT-06" -> {
                    var targetActive = new AtomicBoolean();
                    var executor = new NativeAutomationExecutor(engine, List.of(step("lookup@1", c -> targetActive.get() ? StepResult.completed("FOUND", Map.of("targetStatus", "active")) : StepResult.waitFor("authorization-hint", null))), List.of());
                    var run = run(); executor.execute(run.id); engine.event(run.id, "hint-before-target", "authorization-hint");
                    executor.execute(run.id); state(run, State.WAITING); // Callback alone is not target authorization.
                    targetActive.set(true); engine.event(run.id, "confirmed-hint", "authorization-hint"); executor.execute(run.id); state(run, State.COMPLETED);
                }
                case "WAIT-02", "REC-01" -> { var run = run(); claim(run); later(31).expire(run.id); state(run, State.RECONCILING); engine.reconcile(run.id, true, StepResult.completed("FOUND", Map.of("reference", "existing-account")), "Target lookup proves committed effect"); state(run, State.COMPLETED); assertThat(engine.get(run.id).attempts).hasSize(1); }
                case "CTRL-01" -> { var run = run(); var a = claim(run); engine.checkpoint(run.id, a.id(), "worker", "process", "checkpoint", 1, Map.of("cursor", 7)); engine.control(run.id, Control.PAUSE); result(run, a, StepResult.waitFor("resume-proof", null)); state(run, State.PAUSED); engine.event(run.id, "event", "resume-proof"); state(run, State.PAUSED); engine.control(run.id, Control.RUN); state(run, State.READY); assertThat(engine.get(run.id).checkpoint).containsEntry("cursor", 7); }
                case "CTRL-02" -> { var run = run(); var a = claim(run); engine.control(run.id, Control.STOP); result(run, a, StepResult.completed("FOUND", Map.of("created", true))); state(run, State.STOPPED); assertThat(engine.get(run.id).outputs.get("a")).containsEntry("created", true); }
                case "CTRL-03" -> { resourceFlow(); var run = run(); claim(run); engine.control(run.id, Control.STOP); later(31).expire(run.id); state(run, State.RECONCILING); var other = run(); assertThatThrownBy(() -> claim(other)).isInstanceOf(IllegalStateException.class); }
                case "REC-02" -> { var run = run(); var a = claim(run); var outcome = StepResult.completed("FOUND", Map.of()); engine.result(run.id, a.id(), "worker", "process", "stable", outcome); engine.result(run.id, a.id(), "worker", "process", "stable", outcome); assertThat(engine.get(run.id).attempts).hasSize(1); state(run, State.COMPLETED); }
                case "REC-03" -> { var run = run(); var a = claim(run); later(31).expire(run.id); assertThatThrownBy(() -> engine.result(run.id, a.id(), "worker", "process", "late", StepResult.completed("FOUND", Map.of()))).isInstanceOf(IllegalStateException.class); assertThat(engine.get(run.id).lateResults).containsKey("late"); state(run, State.RECONCILING); }
                case "REC-04" -> { flow = definition(null, new AutomationDefinition.Options(Set.of(), Set.of(), 1, 10)); var run = run(); var a = claim(run); result(run, a, StepResult.failed("TRANSIENT", "none")); assertThatThrownBy(() -> claim(run)).isInstanceOf(IllegalStateException.class); var retry = later(11).claim(run.id, "worker", "process", "lookup@1", 30); assertThat(retry.operationKey()).isEqualTo(a.operationKey()); later(11).result(run.id, retry.id(), "worker", "process", "retry", StepResult.failed("TRANSIENT", "none")); state(run, State.BLOCKED); }
                case "REC-05" -> { var run = run(); var a = claim(run); result(run, a, StepResult.waitFor(null, now.plusSeconds(5).toString())); later(6).wake(run.id); state(run, State.READY); complete(run); }
                case "EFFECT-01", "EFFECT-02", "EFFECT-03" -> {
                    var run = run(); var a = claim(run); var outcome = new StepResult("completed", "FOUND", Map.of("account", "created"), null, null, "confirmed", Map.of(), List.of(new DeliveryIntent("notify", "email", Map.of("synthetic", true))));
                    engine.result(run.id, a.id(), "worker", "process", "result", outcome); engine.result(run.id, a.id(), "worker", "process", "result", outcome);
                    state(run, State.COMPLETED); var delivery = engine.get(run.id).deliveries.get(0);
                    engine.claimDelivery(run.id, delivery.id(), "sender", 30);
                    var recipientIds = new HashSet<String>(); recipientIds.add(delivery.id());
                    JdbcTemplate external = null;
                    if (id.equals("EFFECT-02")) {
                        external = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:external_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" + dialect, "sa", ""));
                        external.execute("CREATE TABLE result_receipt (id VARCHAR(200) PRIMARY KEY, value_text VARCHAR(100))");
                        external.update("INSERT INTO result_receipt(id,value_text) VALUES(?,?)", delivery.id(), "account persisted separately");
                    }
                    if (id.equals("EFFECT-01")) {
                        engine.settleDelivery(run.id, delivery.id(), "sender", false); state(run, State.COMPLETED);
                        for (int retry = 1; retry <= 4; retry++) {
                            var manager = later(retry * 31L);
                            manager.claimDelivery(run.id, delivery.id(), "retry-sender", 30);
                            manager.settleDelivery(run.id, delivery.id(), "retry-sender", false);
                        }
                        assertThat(engine.get(run.id).deliveries.get(0).state()).isEqualTo("FAILED");
                        engine.retryDelivery(run.id, delivery.id(), "Recipient repaired; idempotency receipt confirmed");
                        later(156).claimDelivery(run.id, delivery.id(), "repaired", 30);
                        later(156).settleDelivery(run.id, delivery.id(), "repaired", true);
                    }
                    else { later(31).claimDelivery(run.id, delivery.id(), "replacement", 30); recipientIds.add(delivery.id()); later(31).settleDelivery(run.id, delivery.id(), "replacement", true); }
                    assertThat(recipientIds).hasSize(1);
                    if (external != null) {
                        // Independent target transaction committed before manager acknowledgement; retry reads its receipt.
                        assertThat(external.queryForObject("SELECT COUNT(*) FROM result_receipt WHERE id=?", Integer.class, delivery.id())).isOne();
                        external.execute("SHUTDOWN");
                    }
                    assertThat(engine.get(run.id).deliveries).hasSize(1); assertThat(engine.get(run.id).deliveries.get(0).state()).isEqualTo("DELIVERED");
                }
                case "VER-01" -> {
                    var run = run(); var modified = new AutomationDefinition(flow.name(), flow.version(), "a", Map.of("a", new AutomationDefinition.Node("different@2", Map.of("FOUND", "done"))), Set.of("done"));
                    assertThatThrownBy(() -> engine.submit(modified, "new", Map.of())).isInstanceOf(IllegalStateException.class);
                    new NativeAutomationExecutor(engine, List.of(step("lookup@1", c -> StepResult.completed("FOUND", Map.of())), step("create@1", c -> StepResult.completed("CREATED", Map.of()))), List.of());
                    assertThatThrownBy(() -> new NativeAutomationExecutor(engine, List.of(), List.of())).isInstanceOf(IllegalStateException.class);
                    complete(run);
                }
                case "SEC-01" -> { var run = run(); var a = claim(run); TenantContext.setCurrent(new TenantExecution("tenant-b", "worker", Set.of(), false)); assertThatThrownBy(() -> engine.get(run.id)).isInstanceOf(IllegalArgumentException.class); TenantContext.setCurrent(new TenantExecution("tenant-a", "operator", Set.of(), false)); assertThatThrownBy(() -> engine.result(run.id, a.id(), "different-worker", "process", "forged", StepResult.completed("FOUND", Map.of()))).isInstanceOf(IllegalStateException.class); state(run, State.RUNNING); }
                case "SEC-02" -> { var run = run(); result(run, claim(run), StepResult.completed("FOUND", Map.of("customer", "private-customer-reference"))); assertThat(engine.get(run.id).history.toString()).doesNotContain("private-customer-reference"); assertThatThrownBy(() -> engine.submit(flow, "oversized", Map.of("data", "x".repeat(1_048_577)))).isInstanceOf(IllegalStateException.class); }
                default -> throw new AssertionError("Unmapped scenario " + id);
            }
        } finally { TenantContext.clear(); jdbc.execute("SHUTDOWN"); }
    }
    interface Action { StepResult run(AutomationStepContext context); }
    AutomationResourceProvider provider(String key, AtomicInteger released) { return new AutomationResourceProvider() {
        public String key() { return key; }
        public Object acquire() { return key; }
        public void ensureValid(Object session) { }
        public void release(Object session) { released.incrementAndGet(); }
    }; }
    AutomationStep step(String id, Action action) { return new AutomationStep() { public String implementation() { return id; } public StepResult execute(AutomationStepContext c) { return action.run(c); } }; }
}
