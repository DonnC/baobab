package com.baobab.server.bot;

import com.baobab.core.Baobab;
import com.baobab.core.bot.BaobabBots;
import com.baobab.core.bot.BotHold;
import com.baobab.core.bot.BotRunState;
import com.baobab.core.bot.BotRunView;
import com.baobab.core.bot.BotStart;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabBotException;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.job.JobQueues;
import com.baobab.core.lock.BaobabLock;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.CommittedEffects;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * {@code Baobab.bots()}. Starting from Java is trusted app code (REST checks the Bot's {@code start} right); reading a
 * run needs read on Bot Run, and the controls need its {@code operate} action, unless the caller is the system.
 */
@Service
public class BotService implements BaobabBots {
    static final String QUEUE = "bots";
    static final String OPERATE = "operate";
    static final int MAX_EACH = 500;
    /** A run not yet picked up is looked at again after this, in case its visit was lost. */
    static final Duration SAFETY_NET = Duration.ofMinutes(2);

    private final BotCatalog catalog;
    private final BotRecords records;
    private final BotHolds holds;
    private final JobManager jobs;
    private final JobQueues queues;
    private final Duration longestWait;

    BotService(BotCatalog catalog, BotRecords records, BotHolds holds, JobManager jobs, JobQueues queues,
               @Value("${baobab.bots.longest-wait:30d}") Duration longestWait) {
        this.catalog = catalog;
        this.records = records;
        this.holds = holds;
        this.jobs = jobs;
        this.queues = queues;
        this.longestWait = longestWait;
    }

    // ---------------------------------------------------------------- starting

    @Override
    public String start(String bot, BotStart start) {
        BotCatalog.Entry entry = catalog.require(bot);
        String tenant = TenantContext.requireTenantId();
        String startedBy = start.startedBy() != null ? start.startedBy()
                : TenantContext.current().map(TenantExecution::userId).filter(user -> user != null && !user.isBlank()).orElse("code");
        return system(tenant, () -> {
            if (start.key() != null) {
                try (BaobabLock ignored = Baobab.locks().acquire(keyLock(entry.name(), start.key()), Duration.ofSeconds(30),
                        Duration.ofSeconds(5)).orElseThrow(() -> BaobabBotException.refused("Another start with this key is under way."))) {
                    Optional<BaobabDocument> same = records.unfinishedWithKey(entry.name(), start.key());
                    if (same.isPresent()) return same.get().getName();
                    return create(tenant, entry, start, startedBy);
                }
            }
            return create(tenant, entry, start, startedBy);
        });
    }

    private String create(String tenant, BotCatalog.Entry entry, BotStart start, String startedBy) {
        String state = records.bot(entry.name()).map(bot -> BotRecords.text(bot, "state")).orElse("On");
        boolean off = "Off".equals(state);
        Map<String, Object> values = new HashMap<>();
        values.put("bot", entry.name());
        values.put("state", off ? BotRunState.NOT_STARTED.label() : BotRunState.QUEUED.label());
        if (off) values.put("reason", "The bot is off.");
        values.put("reference_type", start.referenceType());
        values.put("reference_name", start.referenceName());
        values.put("run_key", start.key());
        values.put("parent_run", start.parent());
        values.put("started_by", startedBy);
        values.put("input", BotRecords.json(start.input(), BotRunContext.MAX_JSON, "The input"));
        values.put("wake_at", off ? null : Instant.now().plus(SAFETY_NET));
        String id = records.newRun(values).getName();
        if (!off) CommittedEffects.run(() -> enqueue(tenant, id));
        return id;
    }

    @Override
    public List<String> startEach(String bot, List<? extends BaobabDocument> list) {
        if (list.size() > MAX_EACH) {
            throw new BaobabValidationException("startEach starts at most " + MAX_EACH + " runs; call it in pages from a background job.");
        }
        List<String> ids = new ArrayList<>();
        for (BaobabDocument record : list) ids.add(start(bot, BotStart.about(record)));
        return ids;
    }

    /** Queues a visit of the run, in the bots queue when the server has one. */
    void enqueue(String tenant, String run) {
        String queue = queues.workers().containsKey(QUEUE) ? QUEUE : JobQueues.LONG;
        system(tenant, () -> jobs.enqueue("botVisits", "visit", Map.of("run", run),
                // Its own lane: runs take turns fairly but don't wait for each other's visits; "Runs at once" limits them.
                JobOptions.builder().label("Bot run " + run).queue(queue).referenceType(BotRecords.RUN).referenceName(run)
                        .lane("bot-run:" + run).build()));
    }

    // ---------------------------------------------------------------- signals and reading

    @Override
    public void signal(String run, String name, Map<String, Object> data) {
        if (name == null || name.isBlank() || name.startsWith("_")) throw new BaobabValidationException("A signal needs a name that doesn't start with _.");
        String tenant = TenantContext.requireTenantId();
        system(tenant, () -> {
            BaobabDocument stored = records.run(run).orElseThrow(() -> new BaobabNotFoundException("Bot run", run));
            Map<String, Object> signals = BotRecords.map(stored, "signals");
            signals.put(name, data == null ? Map.of() : data);
            Map<String, Object> values = new HashMap<>();
            values.put("signals", BotRecords.json(signals, BotRunContext.MAX_JSON, "Signals"));
            boolean waiting = BotRunState.WAITING.label().equals(BotRecords.text(stored, "state"))
                    && ("signal:" + name).equals(BotRecords.text(stored, "waiting_for"));
            if (waiting) values.put("wake_at", Instant.now().plus(SAFETY_NET));
            records.updateRun(run, values);
            if (waiting) CommittedEffects.run(() -> enqueue(tenant, run));
            return null;
        });
    }

    @Override
    public Optional<BotRunView> get(String run) {
        if (!systemCaller() && !Baobab.can(BotRecords.RUN, "read")) throw new BaobabPermissionDeniedException("Not permitted to see bot runs.");
        return system(TenantContext.requireTenantId(), () -> records.run(run).map(this::view));
    }

    /** A run as the engine sees it; no permission check. */
    BotRunView view(String run) {
        return records.run(run).map(this::view).orElseThrow(() -> new BaobabNotFoundException("Bot run", run));
    }

    BotRunView view(BaobabDocument run) {
        return new BotRunView(run.getName(), records.botName(run), BotRunState.of(BotRecords.text(run, "state")),
                blank(BotRecords.text(run, "reason")), blank(BotRecords.text(run, "reference_type")), blank(BotRecords.text(run, "reference_name")),
                records.runName(run, "parent_run"), BotRecords.map(run, "input"), BotRecords.map(run, "result"),
                instant(run.fieldValue("started_at")), instant(run.fieldValue("finished_at")), false);
    }

    @Override
    public boolean busy(String bot) {
        return system(TenantContext.requireTenantId(), () -> records.anyUnfinished(bot));
    }

    Duration longestWait() {
        return longestWait;
    }

    // ---------------------------------------------------------------- controls

    @Override
    public void pause(String run) {
        control(run, (stored, state, by) -> {
            if (state == BotRunState.RUNNING) return flag(stored, BotRunContext.PAUSE, by);
            if (state == BotRunState.QUEUED || state == BotRunState.WAITING) {
                Map<String, Object> values = new HashMap<>();
                values.put("state", BotRunState.PAUSED.label());
                values.put("reason", "Paused by " + by + ".");
                values.put("wake_at", null);
                return values;
            }
            throw BaobabBotException.refused("A " + state.label().toLowerCase() + " run can't be paused.");
        });
    }

    @Override
    public void resume(String run) {
        String tenant = TenantContext.requireTenantId();
        control(run, (stored, state, by) -> {
            if (state != BotRunState.PAUSED) throw BaobabBotException.refused("Only a paused run can be resumed.");
            return cleared(stored, BotRunState.QUEUED, "Resumed by " + by + ".");
        });
        CommittedEffects.run(() -> enqueue(tenant, run));
    }

    @Override
    public void stop(String run) {
        String tenant = TenantContext.requireTenantId();
        BotRunState before = control(run, (stored, state, by) -> {
            if (state == BotRunState.RUNNING) return flag(stored, BotRunContext.STOP, by);
            if (state.finished()) throw BaobabBotException.refused("The run has already finished.");
            Map<String, Object> values = new HashMap<>();
            values.put("state", BotRunState.STOPPED.label());
            values.put("reason", "Stopped by " + by + ".");
            values.put("finished_at", Instant.now());
            values.put("wake_at", null);
            return values;
        });
        if (before != BotRunState.RUNNING) CommittedEffects.run(() -> wakeWaiters(tenant, run));
        stopChildren(run);
    }

    /** Stopping a run stops the runs it started that haven't finished, and theirs, a page at a time. */
    private void stopChildren(String parent) {
        for (int page = 0; ; page++) {
            List<BaobabDocument> children = records.children(parent, CHILD_PAGE, page * CHILD_PAGE);
            for (BaobabDocument child : children) {
                if (BotRunState.of(BotRecords.text(child, "state")).finished()) continue;
                try {
                    stop(child.getName());
                } catch (BaobabBotException alreadyFinished) {
                    // Finished between the read and the stop.
                }
            }
            if (children.size() < CHILD_PAGE) return;
        }
    }

    private static final int CHILD_PAGE = 200;

    @Override
    public void tryAgain(String run) {
        String tenant = TenantContext.requireTenantId();
        control(run, (stored, state, by) -> {
            if (state != BotRunState.FAILED && state != BotRunState.NEEDS_CHECKING && state != BotRunState.NOT_STARTED) {
                throw BaobabBotException.refused("Only a failed, needs checking or not started run can be tried again.");
            }
            for (BaobabDocument step : records.steps(run)) {
                String status = BotRecords.text(step, "status");
                if ("Running".equals(status) || "Failed".equals(status)) {
                    records.updateStep(step, Map.of("status", "Failed", "note", "Tried again by " + by + "."));
                }
            }
            Map<String, Object> values = cleared(stored, BotRunState.QUEUED, "Tried again by " + by + ".");
            values.put("finished_at", null);
            return values;
        });
        CommittedEffects.run(() -> enqueue(tenant, run));
    }

    private static final int CONTROL_ATTEMPTS = 5;

    private interface Change {
        Map<String, Object> apply(BaobabDocument stored, BotRunState state, String by);
    }

    /** Applies one control to the run and returns the state it was in; callers queue follow-up work after this returns. */
    private BotRunState control(String run, Change change) {
        if (!systemCaller() && !Baobab.can(BotRecords.RUN, OPERATE)) throw new BaobabPermissionDeniedException("Not permitted to operate bot runs.");
        String actor = who();
        return system(TenantContext.requireTenantId(), () -> {
            // The run's own visit may save it at the same moment: reload and apply the change again.
            for (int attempt = 1; ; attempt++) {
                BaobabDocument stored = records.run(run).orElseThrow(() -> new BaobabNotFoundException("Bot run", run));
                BotRunState state = BotRunState.of(BotRecords.text(stored, "state"));
                Map<String, Object> values = change.apply(stored, state, actor);
                try {
                    records.updateRun(run, values);
                    return state;
                } catch (BaobabConflictException changed) {
                    if (attempt == CONTROL_ATTEMPTS) throw changed;
                }
            }
        });
    }

    private Map<String, Object> flag(BaobabDocument stored, String flag, String by) {
        Map<String, Object> signals = BotRecords.map(stored, "signals");
        signals.put(flag, by);
        return Map.of("signals", BotRecords.json(signals, BotRunContext.MAX_JSON, "Signals"));
    }

    private static Map<String, Object> cleared(BaobabDocument stored, BotRunState state, String reason) {
        Map<String, Object> signals = BotRecords.map(stored, "signals");
        signals.remove(BotRunContext.STOP);
        signals.remove(BotRunContext.PAUSE);
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("state", state.label());
        values.put("reason", reason);
        values.put("waiting_for", null);
        values.put("wake_at", Instant.now().plus(SAFETY_NET));
        values.put("signals", BotRecords.json(signals, BotRunContext.MAX_JSON, "Signals"));
        return values;
    }

    /** Runs waiting for {@code run} to finish are looked at now. */
    void wakeWaiters(String tenant, String run) {
        system(tenant, () -> {
            for (BaobabDocument waiting : records.waitingFor("run:" + run, 200)) {
                records.updateRun(waiting.getName(), Map.of("wake_at", Instant.now().plus(SAFETY_NET)));
                enqueue(tenant, waiting.getName());
            }
            return null;
        });
    }

    // ---------------------------------------------------------------- holds

    @Override
    public void hold(String target, Duration time, String reason) {
        if (!systemCaller() && !Baobab.can(BotRecords.RUN, OPERATE)) throw new BaobabPermissionDeniedException("Not permitted to hold bot targets.");
        holds.put(target, time, reason);
    }

    @Override
    public void release(String target) {
        if (!systemCaller() && !Baobab.can(BotRecords.RUN, OPERATE)) throw new BaobabPermissionDeniedException("Not permitted to lift holds.");
        holds.release(target);
        String tenant = TenantContext.requireTenantId();
        system(tenant, () -> {
            for (BaobabDocument waiting : records.waitingFor("hold:" + target, 500)) {
                records.updateRun(waiting.getName(), Map.of("wake_at", Instant.now().plus(SAFETY_NET)));
                enqueue(tenant, waiting.getName());
            }
            return null;
        });
    }

    @Override
    public List<BotHold> holds() {
        return holds.all();
    }

    // ---------------------------------------------------------------- helpers

    private static boolean systemCaller() {
        return TenantContext.current().map(TenantExecution::systemMode).orElse(true);
    }

    /** A lock name for one bot and key: the key may hold any character, so it is hashed. */
    private static String keyLock(String bot, String key) {
        return "bot-key." + UUID.nameUUIDFromBytes((bot + "\n" + key).getBytes(StandardCharsets.UTF_8));
    }

    private static String who() {
        return TenantContext.current().map(TenantExecution::userId).filter(user -> user != null && !user.isBlank()).orElse("system");
    }

    static <T> T system(String tenant, Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(tenant), work);
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof LocalDateTime local) return local.toInstant(ZoneOffset.UTC);
        try {
            return Instant.parse(value.toString());
        } catch (DateTimeParseException notAnInstant) {
            return null;
        }
    }
}
