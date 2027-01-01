package com.baobab.core.automation;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;

class AutomationEngineTest {
    JdbcTemplate jdbc;
    AutomationEngine engine;
    Clock clock = Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC);
    ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();

    @BeforeEach void setup() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of(), false));
        jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        engine = new AutomationEngine(new JdbcAutomationStore(jdbc, mapper), mapper, clock);
    }
    @AfterEach void clear() { TenantContext.clear(); }

    AutomationDefinition flow() {
        return new AutomationDefinition("customer.open", "1", "lookup", Map.of(
            "lookup", new AutomationDefinition.Node("customer.lookup@1", Map.of("FOUND", "done", "NOT_FOUND", "create")),
            "create", new AutomationDefinition.Node("customer.create@1", Map.of("CREATED", "done"))), Set.of("done"));
    }
    AutomationRun submit() { return engine.submit(flow(), "request-1", Map.of("customer", "synthetic")); }

    @Test void idleDispatcherPassesKeepTheRevisionSoGuardedDataUpdatesSucceed() {
        var run = submit();
        engine.control(run.id, AutomationRun.Control.PAUSE);
        long seen = engine.get(run.id).revision;
        String updatedAt = engine.get(run.id).updatedAt;
        for (int tick = 0; tick < 3; tick++) { engine.expire(run.id); engine.wake(run.id); engine.defer(run.id, "idle"); }
        assertThat(engine.get(run.id).revision).isEqualTo(seen);
        assertThat(engine.get(run.id).updatedAt).isEqualTo(updatedAt);
        var updated = engine.updateData(run.id, seen, Map.of("note", "checked"));
        assertThat(updated.revision).isEqualTo(seen + 1);
        assertThat(updated.data).containsEntry("note", "checked");
        assertThatThrownBy(() -> engine.updateData(run.id, seen, Map.of("note", "stale")))
            .isInstanceOf(IllegalStateException.class);
    }
    @Test void aParentWaitingForItsChildrenWakesWhenTheLastOneFinishes() {
        var parent = submit();
        var a = engine.claim(parent.id, "worker-1", "process-1", "customer.lookup@1", 30);
        var children = IntStream.range(0, 2)
            .mapToObj(i -> engine.submit(flow(), "child-" + i, Map.of("item", i), RunOrigin.child(parent.id))).toList();
        assertThat(children.get(0).parentRun).isEqualTo(parent.id);
        assertThat(children.get(0).rootRun).isEqualTo(parent.id);
        engine.result(parent.id, a.id(), "worker-1", "process-1", "wait", StepResult.waitFor("children", null));
        assertThat(engine.get(parent.id).state).isEqualTo(AutomationRun.State.WAITING);

        finish(children.get(0));
        assertThat(engine.wake(parent.id).state).as("one child still open").isEqualTo(AutomationRun.State.WAITING);
        assertThat(engine.get(parent.id).consumedEvents).isEmpty();
        finish(children.get(1));
        assertThat(engine.wake(parent.id).state).isEqualTo(AutomationRun.State.READY);
        assertThat(engine.get(parent.id).consumedEvents).containsExactly("children:" + children.get(1).id);
    }
    private void finish(AutomationRun run) {
        var claim = engine.claim(run.id, "worker-2", "process-2", "customer.lookup@1", 30);
        engine.result(run.id, claim.id(), "worker-2", "process-2", "done-" + run.id, StepResult.completed("FOUND", Map.of()));
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.COMPLETED);
    }
    @Test void changedStepCodeIsAcceptedOnlyWhileNoUnfinishedRunUsesIt() {
        var store = new JdbcAutomationStore(jdbc, mapper);
        store.pinImplementation("implementation.lookup", "customer.lookup@1", "code-v1");
        store.pinImplementation("implementation.lookup", "customer.lookup@1", "code-v2"); // Nothing in flight: re-pinned.
        var run = submit(); // Uses customer.lookup@1 and is unfinished.
        assertThatThrownBy(() -> store.pinImplementation("implementation.lookup", "customer.lookup@1", "code-v3"))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("1 unfinished run(s)").hasMessageContaining("new version");
        engine.control(run.id, AutomationRun.Control.STOP);
        store.pinImplementation("implementation.lookup", "customer.lookup@1", "code-v3");
    }
    @Test void deduplicatesEquivalentBusinessSubmissionsAndRejectsConflicts() {
        var first = submit();
        assertThat(submit().id).isEqualTo(first.id);
        assertThatThrownBy(() -> engine.submit(flow(), "request-1", Map.of("customer", "different"))).isInstanceOf(IllegalStateException.class);
    }
    @Test void branchesWithoutTreatingNotFoundAsFailure() {
        var run = submit();
        var assignment = engine.claim(run.id, "worker-1", "process-1", "customer.lookup@1", 30);
        engine.result(run.id, assignment.id(), "worker-1", "process-1", "message-1", StepResult.completed("NOT_FOUND", Map.of()));
        var next = engine.get(run.id);
        assertThat(next.node).isEqualTo("create");
        assertThat(next.state).isEqualTo(AutomationRun.State.READY);
        assertThat(next.attempts).hasSize(1);
    }
    @Test void duplicateResultDoesNotAdvanceTwiceAndConflictingDuplicateIsRefused() {
        var run = submit();
        var a = engine.claim(run.id, "worker-1", "process-1", "customer.lookup@1", 30);
        var result = StepResult.completed("FOUND", Map.of());
        engine.result(run.id, a.id(), "worker-1", "process-1", "message-1", result);
        engine.result(run.id, a.id(), "worker-1", "process-1", "message-1", result);
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.COMPLETED);
        assertThat(engine.get(run.id).attempts).hasSize(1);
        assertThatThrownBy(() -> engine.result(run.id, a.id(), "worker-1", "process-1", "message-1", StepResult.completed("NOT_FOUND", Map.of())))
            .isInstanceOf(IllegalStateException.class);
    }
    @Test void isolatesTenantsIncludingReadsAndSubmissionKeys() {
        var run = submit();
        TenantContext.setCurrent(new TenantExecution("tenant-b", "bob", Set.of(), false));
        assertThatThrownBy(() -> engine.get(run.id)).isInstanceOf(IllegalArgumentException.class);
        assertThat(submit().id).isNotEqualTo(run.id);
    }
    @Test void storesEarlyEventsAndWakesExactlyOnce() {
        var run = submit();
        engine.event(run.id, "approval-event", "approval-001");
        var a = engine.claim(run.id, "worker-1", "process-1", "customer.lookup@1", 30);
        engine.result(run.id, a.id(), "worker-1", "process-1", "wait-result", StepResult.waitFor("approval-001", null));
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.READY);
        assertThat(engine.get(run.id).consumedEvents).contains("approval-event");
        engine.event(run.id, "approval-event", "approval-001");
        assertThat(engine.get(run.id).consumedEvents).hasSize(1);
    }
    @Test void pauseDuringWorkSettlesResultWithoutDispatchingNextStep() {
        var run = submit();
        var a = engine.claim(run.id, "worker-1", "process-1", "customer.lookup@1", 30);
        engine.control(run.id, AutomationRun.Control.PAUSE);
        engine.result(run.id, a.id(), "worker-1", "process-1", "result", StepResult.completed("NOT_FOUND", Map.of()));
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.PAUSED);
        assertThat(engine.get(run.id).node).isEqualTo("create");
        assertThatThrownBy(() -> engine.claim(run.id, "worker-1", "process-1", "customer.create@1", 30)).isInstanceOf(IllegalStateException.class);
        engine.control(run.id, AutomationRun.Control.RUN);
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.READY);
    }
    @Test void lostWorkerRequiresReconciliationAndRejectsLateResult() {
        var run = submit();
        var a = engine.claim(run.id, "worker-1", "old-process", "customer.lookup@1", 1);
        var restarted = new AutomationEngine(new JdbcAutomationStore(jdbc, mapper), mapper,
            Clock.fixed(clock.instant().plusSeconds(2), ZoneOffset.UTC));
        restarted.expire(run.id);
        assertThat(restarted.get(run.id).state).isEqualTo(AutomationRun.State.RECONCILING);
        assertThatThrownBy(() -> restarted.result(run.id, a.id(), "worker-1", "old-process", "late", StepResult.completed("FOUND", Map.of())))
            .isInstanceOf(IllegalStateException.class);
        restarted.reconcile(run.id, false, null, "Target confirms no effect");
        var retry = restarted.claim(run.id, "worker-1", "new-process", "customer.lookup@1", 30);
        assertThat(retry.operationKey()).isEqualTo(a.operationKey());
        assertThat(retry.id()).isNotEqualTo(a.id());
    }
    @Test void confirmedEffectCanCompleteAStoppedRunWithoutRepeatingCreation() {
        var run = submit();
        var a = engine.claim(run.id, "w", "p", "customer.lookup@1", 1);
        engine.control(run.id, AutomationRun.Control.STOP);
        var later = new AutomationEngine(new JdbcAutomationStore(jdbc, mapper), mapper,
            Clock.fixed(clock.instant().plusSeconds(2), ZoneOffset.UTC));
        later.expire(run.id);
        later.reconcile(run.id, true, StepResult.completed("FOUND", Map.of()), "Target reference verified");
        assertThat(later.get(run.id).state).isEqualTo(AutomationRun.State.STOPPED);
        assertThat(later.get(run.id).attempts).hasSize(1);
    }
    @Test void unrecognizedOutcomeCannotSilentlyComplete() {
        var run = submit(); var a = engine.claim(run.id, "w", "p", "customer.lookup@1", 30);
        engine.result(run.id, a.id(), "w", "p", "result", StepResult.completed("UNDECLARED", Map.of()));
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.RECONCILING);
    }
    @Test void persistsTimerWaitAcrossManagerRecreation() {
        var run = submit(); var a = engine.claim(run.id, "w", "p", "customer.lookup@1", 30);
        engine.result(run.id, a.id(), "w", "p", "eod", StepResult.waitFor(null, clock.instant().plusSeconds(60).toString()));
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.WAITING);
        var later = new AutomationEngine(new JdbcAutomationStore(jdbc, mapper), mapper,
            Clock.fixed(clock.instant().plusSeconds(61), ZoneOffset.UTC));
        later.wake(run.id);
        assertThat(later.get(run.id).state).isEqualTo(AutomationRun.State.READY);
    }
    @Test void failuresAndUnknownEffectsHaveDifferentStates() {
        var run = submit(); var a = engine.claim(run.id, "w", "p", "customer.lookup@1", 30);
        engine.result(run.id, a.id(), "w", "p", "failure", StepResult.failed("CREDENTIAL_EXPIRED", "none"));
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.BLOCKED);
        engine.retryBlocked(run.id, "Credential rotated and validated");
        var retry = engine.claim(run.id, "w", "p", "customer.lookup@1", 30);
        assertThat(retry.operationKey()).isEqualTo(a.operationKey());
    }

    @Test void jsonNullValuesAndMalformedResultValidationAreHandledExplicitly() {
        var output = new LinkedHashMap<String, Object>(); output.put("optional", null);
        var run = submit(); var a = engine.claim(run.id, "w", "p", "customer.lookup@1", 30);
        engine.result(run.id, a.id(), "w", "p", "nullable", StepResult.completed("FOUND", output));
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.COMPLETED);
        assertThatThrownBy(() -> new StepResult(null, null, null, null, null, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void heartbeatsRequireTheOwningWorkerIncarnation() {
        var run = submit(); var a = engine.claim(run.id, "w", "p", "customer.lookup@1", 1);
        assertThatThrownBy(() -> engine.heartbeat(run.id, a.id(), "w", "foreign", 30)).isInstanceOf(IllegalStateException.class);
        engine.heartbeat(run.id, a.id(), "w", "p", 30);
        var later = new AutomationEngine(new JdbcAutomationStore(jdbc, mapper), mapper,
            Clock.fixed(clock.instant().plusSeconds(2), ZoneOffset.UTC));
        assertThat(later.expire(run.id).state).isEqualTo(AutomationRun.State.RUNNING);
    }
    @Test void aLateFreshEventCannotRacePastAnExpiredWaitDeadline() {
        var run = submit(); var assignment = engine.claim(run.id, "worker", "process", "customer.lookup@1", 30);
        engine.result(run.id, assignment.id(), "worker", "process", "wait", StepResult.waitFor("approval", null));
        engine.deadline(run.id, clock.instant().plusSeconds(5).toString());
        var afterDeadline = new AutomationEngine(new JdbcAutomationStore(jdbc, mapper), mapper,
            Clock.fixed(clock.instant().plusSeconds(6), ZoneOffset.UTC));
        afterDeadline.event(run.id, "late-but-fresh", "approval");
        assertThat(afterDeadline.get(run.id).state).isEqualTo(AutomationRun.State.BLOCKED);
        assertThat(afterDeadline.get(run.id).consumedEvents).doesNotContain("late-but-fresh");
    }
    @Test void additiveOptionalFieldsPreserveAnEquivalentLegacySubmissionReceipt() throws Exception {
        var original = submit();
        jdbc.update("UPDATE tabAutomationRun SET submission_digest='pre-extension-digest' WHERE id=?", original.id);
        assertThat(submit().id).isEqualTo(original.id);
        assertThat(mapper.writeValueAsString(StepResult.completed("FOUND", Map.of()))).doesNotContain("intents");
        var options = new AutomationDefinition.Options(new LinkedHashSet<>(List.of("z", "a")), new LinkedHashSet<>(List.of("reference", "account")), 0, 0);
        assertThat(options.requirements()).containsExactly("a", "z");
        assertThat(options.requiredOutput()).containsExactly("account", "reference");
    }
    @Test void previewTablesAreRenamedNotDropped() {
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        db.execute("CREATE TABLE baobab_automation_run (id VARCHAR(36) PRIMARY KEY, tenant VARCHAR(120), workflow VARCHAR(120), "
            + "instance_key VARCHAR(200), payload TEXT)");
        db.execute("CREATE TABLE baobab_automation_resource (resource_key VARCHAR(200) PRIMARY KEY, owner_run VARCHAR(36), "
            + "worker VARCHAR(200), incarnation VARCHAR(200), quarantined BOOLEAN)");
        db.update("INSERT INTO baobab_automation_run VALUES('old-run','tenant-a','customer.open','k','{}')");
        var upgraded = new AutomationEngine(new JdbcAutomationStore(db, mapper), mapper, clock);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM baobab_automation_run_legacy", Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM baobab_automation_resource_legacy", Integer.class)).isZero();
        assertThat(upgraded.submit(flow(), "request-1", Map.of()).state).isEqualTo(AutomationRun.State.READY);
        new JdbcAutomationStore(db, mapper); // A second start finds nothing to apply.
    }
    @Test void listOrderingUsesCreationTimeRatherThanIsoFractionLexicalAccidents() {
        var first = submit();
        var store = new JdbcAutomationStore(jdbc, mapper);
        var halfSecondLater = new AutomationEngine(store, mapper, Clock.fixed(clock.instant().plusMillis(500), ZoneOffset.UTC));
        var newer = halfSecondLater.submit(flow(), "later", Map.of());
        assertThat(store.list("tenant-a", 10, 0)).extracting(r -> r.id).containsExactly(newer.id, first.id);
    }
    @Test void anAdvisoryCapacityReasonDoesNotTurnResumeIntoAPrerequisiteBlock() {
        var run = submit(); engine.defer(run.id, "Waiting for an eligible implementation");
        engine.control(run.id, AutomationRun.Control.PAUSE);
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.PAUSED);
        engine.control(run.id, AutomationRun.Control.RUN);
        assertThat(engine.get(run.id).state).isEqualTo(AutomationRun.State.READY);
    }

    @Test void exclusiveResourcesStayQuarantinedAfterUnconfirmedCleanup() {
        var store = new JdbcAutomationStore(jdbc, mapper); store.registerResource("cbs-account");
        var definition = new AutomationDefinition("resource-flow", "1", "lookup", Map.of(
            "lookup", new AutomationDefinition.Node("lookup@1", Map.of("FOUND", "done"), "cbs-account")), Set.of("done"));
        var one = engine.submit(definition, "one", Map.of()); var two = engine.submit(definition, "two", Map.of());
        var a = engine.claim(one.id, "w", "p", "lookup@1", 30);
        assertThatThrownBy(() -> engine.claim(two.id, "other", "q", "lookup@1", 30)).isInstanceOf(IllegalStateException.class);
        engine.result(one.id, a.id(), "w", "p", "result", StepResult.completed("FOUND", Map.of()));
        assertThat(engine.get(one.id).state).isEqualTo(AutomationRun.State.QUIESCING);
        engine.release(one.id, a.id(), "w", "p", false);
        engine.release(one.id, a.id(), "w", "p", false);
        assertThatThrownBy(() -> engine.release(one.id, a.id(), "w", "p", true)).isInstanceOf(IllegalStateException.class);
        assertThat(engine.get(one.id).state).isEqualTo(AutomationRun.State.RECONCILING);
        assertThatThrownBy(() -> engine.claim(two.id, "other", "q", "lookup@1", 30)).isInstanceOf(IllegalStateException.class);
        engine.confirmResourceCleanup(one.id, "Verified logout on target");
        assertThat(engine.get(one.id).state).isEqualTo(AutomationRun.State.RECONCILING);
        engine.claim(two.id, "other", "q", "lookup@1", 30);
    }

    @Test void twoManagersCannotClaimTheSameRun() throws Exception {
        var run = submit();
            var pool = Executors.newFixedThreadPool(2);
            try {
                var tasks = List.<Callable<Boolean>>of(() -> attemptClaim(run.id, "w1"), () -> attemptClaim(run.id, "w2"));
                var results = pool.invokeAll(tasks);
                assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(true, false);
            } finally { pool.shutdownNow(); }
    }
    private boolean attemptClaim(String run, String worker) {
        return TenantContext.callAs(new TenantExecution("tenant-a", "alice", Set.of(), false), () -> {
            try { engine.claim(run, worker, "process", "customer.lookup@1", 30); return true; }
            catch (IllegalStateException unavailable) { return false; }
        });
    }

    @Test void actualFileDatabaseRetainsWaitAndCheckpointAcrossShutdown(@TempDir Path folder) {
        var disk = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:file:" + folder.resolve("automation").toString().replace('\\', '/'), "sa", ""));
        var first = new AutomationEngine(new JdbcAutomationStore(disk, mapper), mapper, clock);
        var run = first.submit(flow(), "disk", Map.of("customer", "synthetic"));
        var assignment = first.claim(run.id, "worker", "p", "customer.lookup@1", 30);
        first.result(run.id, assignment.id(), "worker", "p", "wait", new StepResult("waiting", null, Map.of(), "eod-ended", null, "none", Map.of("cursor", "record-17")));
        disk.execute("SHUTDOWN");
        var second = new AutomationEngine(new JdbcAutomationStore(disk, mapper), mapper, clock);
        assertThat(second.get(run.id).checkpoint).containsEntry("cursor", "record-17");
        assertThat(second.get(run.id).state).isEqualTo(AutomationRun.State.WAITING);
        second.event(run.id, "eod-event", "eod-ended");
        assertThat(second.get(run.id).state).isEqualTo(AutomationRun.State.READY);
    }
}
