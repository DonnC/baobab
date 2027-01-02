package com.baobab.server.bot;

import com.baobab.core.Baobab;
import com.baobab.core.bot.Bot;
import com.baobab.core.bot.BotHold;
import com.baobab.core.bot.BotResource;
import com.baobab.core.bot.BotRun;
import com.baobab.core.bot.BotRunState;
import com.baobab.core.bot.BotRunView;
import com.baobab.core.bot.BotSignal;
import com.baobab.core.bot.BotStart;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabBotException;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.files.BaobabFiles;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabJsonUtils;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One visit's view of a run. Steps are matched by name and by how many times that name came before in this visit; a
 * finished step returns its saved result, an interrupted one runs its check, and anything else runs its work. Record
 * writes go through {@link #system}, as the workspace's system user; the bot's own calls run as the run's user.
 */
final class BotRunContext implements BotRun {
    private static final Logger log = LoggerFactory.getLogger(BotRunContext.class);
    static final int MAX_JSON = 64 * 1024;
    static final int MAX_STEP_RESULT = 16 * 1024;
    static final int MAX_NOTE = 2_000;
    static final int MAX_CHILDREN = 500;
    /** Waits shorter than this stay in place; longer ones park the run. */
    static final Duration IN_PLACE = Duration.ofSeconds(30);
    static final String STOP = "_stop";
    static final String PAUSE = "_pause";

    private final String tenant;
    private final String id;
    private final BotCatalog.Entry entry;
    private final String user;
    private final @Nullable String parent;
    private final Settings settings;
    private final Map<String, Object> input;
    private final int tryLaters;
    private final @Nullable String referenceType;
    private final @Nullable String referenceName;
    private final BotRecords records;
    private final BotService bots;
    private final BotHolds holds;
    private final BotCatalog catalog;

    private final Map<String, BaobabDocument> steps = new HashMap<>();
    private final Map<String, Integer> seen = new HashMap<>();
    private final Map<String, Object> remembered;
    private final Map<String, Object> opened = new LinkedHashMap<>();
    /** Who started the run from Desk or REST, who then watches its progress in their top bar; null for code and child runs. */
    private final @Nullable String watcher;
    private Map<String, Object> result = Map.of();
    private int seq;
    private long progressWritten;
    private boolean documentRead;
    private @Nullable BaobabDocument document;

    BotRunContext(String tenant, BaobabDocument run, BotCatalog.Entry entry, String user, Settings settings,
                  BotRecords records, BotService bots, BotHolds holds, BotCatalog catalog) {
        this.tenant = tenant;
        this.id = run.getName();
        this.entry = entry;
        this.user = user;
        this.parent = records.runName(run, "parent_run");
        this.settings = settings;
        this.input = Map.copyOf(BotRecords.map(run, "input"));
        this.remembered = BotRecords.map(run, "remembered");
        this.tryLaters = BotRecords.number(run, "try_laters", 0);
        this.referenceType = blankToNull(BotRecords.text(run, "reference_type"));
        this.referenceName = blankToNull(BotRecords.text(run, "reference_name"));
        this.watcher = watcherOf(run, parent);
        this.records = records;
        this.bots = bots;
        this.holds = holds;
        this.catalog = catalog;
        List<BaobabDocument> stored = system(() -> records.steps(id));
        for (BaobabDocument step : stored) {
            steps.put(BotRecords.text(step, "step") + "#" + BotRecords.number(step, "occurrence", 0), step);
        }
        this.seq = stored.size();
    }

    // ---------------------------------------------------------------- the visit

    /** Runs the bot's code once and says how the visit ended. Resources it opened are closed. */
    BotOutcome execute(Bot bot) {
        try {
            bot.run(this);
            return BotOutcome.done(result);
        } catch (BotOutcome.End end) {
            return end.outcome();
        } catch (BaobabBotException stop) {
            return switch (stop.getReason()) {
                case TRY_LATER -> BotOutcome.tryLater(stop.getMessage(), Instant.now().plus(stop.after() != null ? stop.after() : backOff()));
                case NEEDS_PERSON -> BotOutcome.needsChecking(stop.getMessage(), null);
                case REFUSED -> failedBy(bot, stop);
            };
        } catch (StepFailed failed) {
            return failedBy(bot, failed.getCause() instanceof Exception cause ? cause : failed);
        } catch (Exception error) {
            return failedBy(bot, error);
        } finally {
            closeResources();
        }
    }

    Map<String, Object> result() {
        return result;
    }

    private BotOutcome failedBy(Bot bot, Exception error) {
        try {
            bot.onFailure(this, error);
        } catch (RuntimeException ignored) {
            log.warn("onFailure of bot {} failed: {}", entry.name(), ignored.getMessage());
        }
        return BotOutcome.failed(message(error), error);
    }

    private Duration backOff() {
        return switch (tryLaters) {
            case 0 -> Duration.ofMinutes(1);
            case 1 -> Duration.ofMinutes(5);
            case 2 -> Duration.ofMinutes(15);
            default -> Duration.ofHours(1);
        };
    }

    // ---------------------------------------------------------------- facts

    @Override public String id() { return id; }
    @Override public String bot() { return entry.name(); }
    @Override public @Nullable String parent() { return parent; }
    @Override public String user() { return user; }
    @Override public Settings settings() { return settings; }

    @Override
    public @Nullable BaobabDocument document() {
        if (!documentRead) {
            documentRead = true;
            document = referenceType == null ? null : Baobab.get(referenceType, referenceName).orElse(null);
        }
        return document;
    }

    @Override
    public <T extends BaobabDocument> @Nullable T document(Class<T> type) {
        BaobabDocument found = document();
        if (found == null) return null;
        if (type.isInstance(found)) return type.cast(found);
        throw new BaobabValidationException("The run's record is a " + found.getClass().getSimpleName() + ", not a " + type.getSimpleName() + ".");
    }

    @Override
    public Map<String, Object> input() {
        return input;
    }

    @Override
    public <T> @Nullable T input(String key, Class<T> type) {
        return BaobabJsonUtils.convert(input.get(key), type);
    }

    // ---------------------------------------------------------------- steps

    @Override
    public <T> @Nullable T step(String name, Action<T> action) {
        return step(name, 1, null, action);
    }

    @Override
    public <T> @Nullable T step(String name, @Nullable Action<T> check, Action<T> action) {
        return step(name, 1, check, action);
    }

    @Override
    public void step(String name, Task task) {
        step(name, 1, null, () -> {
            task.run();
            return null;
        });
    }

    @Override
    public <T> @Nullable T step(String name, int tries, @Nullable Action<T> check, Action<T> action) {
        requireName(name);
        if (tries < 1 || tries > 10) throw new BaobabValidationException("A step is tried 1 to 10 times.");
        checkControls();
        String key = next(name);
        BaobabDocument stored = steps.get(key);
        String status = stored == null ? "" : BotRecords.text(stored, "status");
        if ("Done".equals(status) || "Skipped".equals(status)) return replay(stored);
        if ("Running".equals(status)) {
            T checked = check == null ? null : attempt(check);
            if (checked != null) {
                finish(stored, "Done", checked, "Checked after an interruption.");
                return checked;
            }
            throw new BotOutcome.End(BotOutcome.needsChecking("Step \"" + name + "\" was interrupted and may be half done. "
                    + "Check the other system, then Try again.", null));
        }
        BaobabDocument row = stored == null ? newStep(name, key) : restart(stored);
        int tried = BotRecords.number(row, "tries", 1);
        for (int attempt = 1; ; attempt++) {
            try {
                T value = action.run();
                finish(row, "Done", value, null);
                return value;
            } catch (BaobabBotException stop) {
                finish(row, stop.getReason() == BaobabBotException.Reason.TRY_LATER ? "Waiting" : "Failed", null, stop.getMessage());
                throw stop;
            } catch (BotOutcome.End end) {
                finish(row, "Waiting", null, end.outcome().reason());
                throw end;
            } catch (Exception error) {
                if (attempt >= tries) {
                    finish(row, "Failed", null, message(error));
                    throw error instanceof RuntimeException runtime ? runtime : new StepFailed(error);
                }
                Map<String, Object> retry = Map.of("tries", tried + attempt, "note", note(message(error)));
                BaobabDocument current = row;
                row = system(() -> records.updateStep(current, retry));
                steps.put(key, row);
                sleep(Duration.ofSeconds(1L << (attempt - 1)));
            }
        }
    }

    // ---------------------------------------------------------------- small values, progress, result, files

    @Override
    public void remember(String key, Object value) {
        remembered.put(requireName(key), value);
        String json = BotRecords.json(remembered, MAX_JSON, "What the run remembers");
        system(() -> records.updateRun(id, Map.of("remembered", json)));
    }

    @Override
    public <T> @Nullable T recall(String key, Class<T> type) {
        return BaobabJsonUtils.convert(remembered.get(key), type);
    }

    @Override
    public void progress(long done, long total) {
        long now = System.currentTimeMillis();
        if (now - progressWritten < 1_000 && done < total) return;
        progressWritten = now;
        system(() -> records.updateRun(id, Map.of("progress_done", done, "progress_total", total)));
        if (watcher != null) Baobab.progress(progressKey(id)).shownTo(watcher).at(done, total, entry.name());
    }

    /** The key of a run's live progress, as the person who started it sees it. */
    static String progressKey(String runId) {
        return "bot-run:" + runId;
    }

    /** The person who started a top-level run; code ("code") and runs started by other runs have nobody watching. */
    static @Nullable String watcherOf(BaobabDocument run, @Nullable String parent) {
        String startedBy = blankToNull(BotRecords.text(run, "started_by"));
        return parent == null && startedBy != null && !"code".equals(startedBy) ? startedBy : null;
    }

    @Override
    public void result(Map<String, Object> values) {
        BotRecords.json(values, MAX_JSON, "The result");
        result = new LinkedHashMap<>(values);
    }

    @Override
    public String attach(String fileName, byte[] content) {
        return attach(fileName, new ByteArrayInputStream(content));
    }

    @Override
    public String attach(String fileName, Path content) {
        return system(() -> Baobab.files().store(fileName, content, runFiles()).id());
    }

    @Override
    public String attach(String fileName, InputStream content) {
        return system(() -> Baobab.files().store(fileName, content, runFiles()).id());
    }

    /** A run's files: in the bot's folder, attached to the run. */
    private BaobabFiles.Options runFiles() {
        return BaobabFiles.Options.in("Bots/" + entry.name()).attachTo(BotRecords.RUN, id);
    }

    // ---------------------------------------------------------------- waiting

    @Override
    public BotSignal waitFor(String signal, Duration limit) {
        requireName(signal);
        return await("wait for " + signal, limit, () -> {
            Map<String, Object> signals = system(() -> BotRecords.map(records.run(id).orElseThrow(), "signals"));
            if (!signals.containsKey(signal)) return null;
            Object data = signals.remove(signal);
            String json = BotRecords.json(signals, MAX_JSON, "Signals");
            system(() -> records.updateRun(id, Map.of("signals", json)));
            return new BotSignal(signal, data instanceof Map<?, ?> values ? castMap(values) : Map.of("value", String.valueOf(data)), false);
        }, () -> "signal:" + signal, "Waiting for \"" + signal + "\"", () -> BotSignal.timedOut(signal));
    }

    // ---------------------------------------------------------------- other bots

    @Override
    public String start(String bot, @Nullable BaobabDocument record, Map<String, Object> values) {
        return step("start " + bot, () -> bots.start(bot, BotStart.none().record(record).with(values).childOf(id).by("bot " + entry.name())));
    }

    @Override
    public BotRunView startAndWait(String bot, @Nullable BaobabDocument record, Duration limit, Map<String, Object> values) {
        String child = start(bot, record, values);
        return awaitRun(child, limit);
    }

    @Override
    public List<String> startAll(String bot, List<? extends BaobabDocument> list, Map<String, Object> values) {
        if (list.size() > MAX_CHILDREN) {
            throw new BaobabValidationException("startAll starts at most " + MAX_CHILDREN + " runs; start more from a background job in pages.");
        }
        List<String> ids = step("start all " + bot, () -> {
            List<String> started = new ArrayList<>();
            for (BaobabDocument record : list) {
                started.add(bots.start(bot, BotStart.none().record(record).with(values).childOf(id).by("bot " + entry.name())));
            }
            return started;
        });
        return ids == null ? List.of() : ids;
    }

    @Override
    public List<BotRunView> waitForAll(List<String> runs, Duration limit) {
        List<String> ids = List.copyOf(runs);
        List<BotRunView> views = await("wait for " + ids.size() + " runs", limit, () -> {
            List<BotRunView> now = ids.stream().map(this::view).toList();
            return now.stream().allMatch(BotRunContext::settled) ? now : null;
        }, () -> ids.stream().map(this::view).filter(view -> !settled(view)).findFirst()
                .map(view -> "run:" + view.id()).orElse("run:" + ids.getFirst()),
                "Waiting for " + ids.size() + " runs", () -> ids.stream().map(this::view)
                        .map(view -> settled(view) ? view : view.withTimedOut()).toList());
        return views == null ? List.of() : views;
    }

    private BotRunView awaitRun(String child, Duration limit) {
        return await("wait for " + child, limit, () -> {
            BotRunView view = view(child);
            return settled(view) ? view : null;
        }, () -> "run:" + child, "Waiting for run " + child, () -> view(child).withTimedOut());
    }

    /** Finished, or stopped for a person: a waiting parent gets its answer either way. */
    private static boolean settled(BotRunView view) {
        return view.state().finished() || view.state() == BotRunState.NEEDS_CHECKING;
    }

    private BotRunView view(String run) {
        return system(() -> bots.view(run));
    }

    // ---------------------------------------------------------------- targets and resources

    @Override
    public void hold(String target, Duration time, String reason) {
        holds.put(target, time, reason);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T resource(String name) {
        BotResource<Object> resource = (BotResource<Object>) catalog.resource(name)
                .orElseThrow(() -> new BaobabConfigurationException("No bot resource is named " + name + "."));
        Object open = opened.get(name);
        if (open == null) holds.anyOf(List.of(name)).ifPresent(BotRunContext::park);
        if (open != null && resource.stillValid(open)) return (T) open;
        if (open != null) close(name, resource, open);
        try {
            Object created = resource.open(this);
            opened.put(name, created);
            return (T) created;
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new StepFailed(failure);
        }
    }

    // ---------------------------------------------------------------- ending

    @Override
    public void needsPerson(String reason) {
        throw new BotOutcome.End(BotOutcome.needsChecking(reason, null));
    }

    @Override
    public void fail(String reason) {
        throw new BotOutcome.End(BotOutcome.failed(reason, null));
    }

    // ---------------------------------------------------------------- inside

    /**
     * A wait as a step: a finished wait returns what it got; otherwise {@code ready} is asked, short waits are kept in
     * place, and longer ones park the run until {@code ready} can change or the limit passes.
     */
    private <T> T await(String name, Duration limit, Supplier<@Nullable T> ready, Supplier<String> waitingFor, String reason,
                        Supplier<T> timedOut) {
        if (limit == null || limit.isNegative() || limit.isZero()) throw new BaobabValidationException("A wait needs a time limit.");
        Duration longest = bots.longestWait();
        if (limit.compareTo(longest) > 0) {
            throw new BaobabValidationException("A wait is at most " + longest.toDays() + " days on this site.");
        }
        checkControls();
        String key = next(name);
        BaobabDocument stored = steps.get(key);
        if (stored != null && ("Done".equals(BotRecords.text(stored, "status")))) return replay(stored);
        BaobabDocument row = stored == null ? newStep(name, key) : stored;
        Instant until = Instant.parse(String.valueOf(BotRecords.map(row, "result").getOrDefault("until",
                Instant.now().plus(limit).toString())));
        if (stored == null || !BotRecords.map(row, "result").containsKey("until")) {
            String json = BotRecords.json(Map.of("until", until.toString()), MAX_STEP_RESULT, "The wait");
            row = system(() -> records.updateStep(stepRow(key), Map.of("status", "Waiting", "result", json, "note", reason)));
            steps.put(key, row);
        }
        while (true) {
            T got = ready.get();
            if (got != null) {
                finish(stepRow(key), "Done", got, null);
                return got;
            }
            Duration left = Duration.between(Instant.now(), until);
            if (left.isNegative() || left.isZero()) {
                T none = timedOut.get();
                finish(stepRow(key), "Done", none, "Timed out.");
                return none;
            }
            if (left.compareTo(IN_PLACE) > 0) throw new BotOutcome.End(BotOutcome.parked(reason, waitingFor.get(), until));
            sleep(Duration.ofSeconds(1));
        }
    }

    /** Stop and pause asked for while running end the visit before the next step; a hold parks it. */
    private void checkControls() {
        Map<String, Object> signals = system(() -> BotRecords.map(records.run(id).orElseThrow(), "signals"));
        if (signals.containsKey(STOP)) throw new BotOutcome.End(BotOutcome.of(BotRunState.STOPPED, "Stopped by " + signals.get(STOP) + "."));
        if (signals.containsKey(PAUSE)) throw new BotOutcome.End(BotOutcome.of(BotRunState.PAUSED, "Paused by " + signals.get(PAUSE) + "."));
        List<String> held = new ArrayList<>(opened.keySet());
        held.add(entry.name());
        holds.anyOf(held).ifPresent(BotRunContext::park);
    }

    private static void park(BotHold hold) {
        throw new BotOutcome.End(BotOutcome.parked("Held: " + hold.reason(), "hold:" + hold.target(), hold.until()));
    }

    private String next(String name) {
        int occurrence = seen.merge(name, 1, Integer::sum) - 1;
        return name + "#" + occurrence;
    }

    private BaobabDocument newStep(String name, String key) {
        int occurrence = Integer.parseInt(key.substring(key.lastIndexOf('#') + 1));
        int order = ++seq;
        BaobabDocument row = system(() -> records.newStep(Map.of("run", id, "seq", order, "step", name, "occurrence", occurrence,
                "status", "Running", "started_at", Instant.now(), "tries", 1)));
        system(() -> records.updateRun(id, Map.of("steps_count", order)));
        steps.put(key, row);
        return row;
    }

    private BaobabDocument restart(BaobabDocument stored) {
        int tries = BotRecords.number(stored, "tries", 1) + 1;
        Map<String, Object> values = new HashMap<>();
        values.put("status", "Running");
        values.put("tries", tries);
        values.put("started_at", Instant.now());
        values.put("finished_at", null);
        BaobabDocument row = system(() -> records.updateStep(stored, values));
        steps.put(BotRecords.text(row, "step") + "#" + BotRecords.number(row, "occurrence", 0), row);
        return row;
    }

    private void finish(BaobabDocument row, String status, @Nullable Object value, @Nullable String note) {
        Map<String, Object> values = new HashMap<>();
        values.put("status", status);
        values.put("finished_at", Instant.now());
        if (value != null) values.put("result", BotRecords.json(stored(value), MAX_STEP_RESULT, "A step's result"));
        if (note != null) values.put("note", note(note));
        BaobabDocument saved = system(() -> records.updateStep(row, values));
        steps.put(BotRecords.text(saved, "step") + "#" + BotRecords.number(saved, "occurrence", 0), saved);
    }

    private BaobabDocument stepRow(String key) {
        return steps.get(key);
    }

    /** A step's value as stored: its class with it, so a replay gives back the same type. */
    private static Map<String, Object> stored(Object value) {
        String type = value instanceof Collection<?> ? "list" : value instanceof Map<?, ?> ? "map" : value.getClass().getName();
        return Map.of("type", type, "value", value);
    }

    @SuppressWarnings("unchecked")
    private <T> @Nullable T replay(BaobabDocument row) {
        Map<String, Object> saved = BotRecords.map(row, "result");
        if (!saved.containsKey("type")) return null;
        String type = String.valueOf(saved.get("type"));
        Object value = saved.get("value");
        if ("list".equals(type) || "map".equals(type) || value == null) return (T) value;
        try {
            Class<?> target = Class.forName(type, true, entry.bot().getClass().getClassLoader());
            return (T) BaobabJsonUtils.convert(value, target);
        } catch (ClassNotFoundException gone) {
            return (T) value;
        }
    }

    private <T> @Nullable T attempt(Action<T> check) {
        try {
            return check.run();
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new StepFailed(failure);
        }
    }

    private void closeResources() {
        for (Map.Entry<String, Object> open : opened.entrySet()) {
            catalog.resource(open.getKey()).ifPresent(resource -> close(open.getKey(), resource, open.getValue()));
        }
        opened.clear();
    }

    @SuppressWarnings("unchecked")
    private void close(String name, BotResource<?> resource, Object open) {
        try {
            ((BotResource<Object>) resource).close(open);
        } catch (Exception failure) {
            log.warn("Closing bot resource {} failed: {}", name, failure.getMessage());
        }
    }

    private <T> T system(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(tenant), work);
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank() || name.length() > 140) throw new BaobabValidationException("A step or key name has 1 to 140 characters.");
        return name;
    }

    private static String note(String text) {
        return text.length() > MAX_NOTE ? text.substring(0, MAX_NOTE) + "…" : text;
    }

    static String message(Throwable error) {
        String message = error.getMessage();
        return error.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> values) {
        return (Map<String, Object>) values;
    }

    private static @Nullable String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static void sleep(Duration time) {
        try {
            Thread.sleep(time);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BotOutcome.End(BotOutcome.queued("The server is stopping.", "restart", Instant.now()));
        }
    }

    /** A checked exception from a bot's work, carried out of a step. */
    static final class StepFailed extends RuntimeException {
        StepFailed(Exception cause) {
            super(cause.getMessage(), cause);
        }
    }
}
