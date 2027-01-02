package com.baobab.server.bot;

import com.baobab.core.Baobab;
import com.baobab.core.bot.BotRun;
import com.baobab.core.bot.BotRunState;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobContinuation;
import com.baobab.core.lock.BaobabLock;
import com.baobab.core.lock.BaobabPermit;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.BaobabExceptionLogger;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * One visit of a run, as a resumable background job: it runs the bot's code until the run ends or parks, then saves how
 * it ended. A server that stops mid-visit leaves the job to be picked up again, and the visit resumes from the run's
 * steps. Only one visit of a run goes at a time, and at most "Runs at once" runs of a bot across all servers.
 */
@Component("botVisits")
public class BotVisits {
    /**
     * How long a visit's hold on its run and its place lasts without renewal. A live visit renews both every third of
     * it, however long its steps take; a server that stops mid-visit stops renewing, so the run is free again within
     * about a minute and is resumed (see {@link BotRecords#due}).
     */
    static final Duration LEASE = Duration.ofMinutes(1);
    static final Duration NO_PLACE = Duration.ofSeconds(15);

    private final BotCatalog catalog;
    private final BotRecords records;
    private final BotService bots;
    private final BotHolds holds;
    private final BaobabExceptionLogger exceptions;

    BotVisits(BotCatalog catalog, BotRecords records, BotService bots, BotHolds holds, BaobabExceptionLogger exceptions) {
        this.catalog = catalog;
        this.records = records;
        this.bots = bots;
        this.holds = holds;
        this.exceptions = exceptions;
    }

    private static final Duration LOOK_AGAIN = Duration.ofSeconds(5);

    @BaobabJob(description = "Runs a bot run until it ends or waits", queue = BotService.QUEUE, resumable = true)
    public JobContinuation visit(Map<String, Object> args) {
        String tenant = TenantContext.requireTenantId();
        String id = String.valueOf(args.get("run"));
        Optional<BaobabLock> lock = system(tenant, () -> Baobab.locks().tryAcquire("bot-run." + id, LEASE));
        if (lock.isEmpty()) {
            // Another visit still holds the run, often one just finishing: look again shortly instead of at the safety net.
            system(tenant, () -> {
                records.run(id).ifPresent(run -> {
                    BotRunState state = BotRunState.of(BotRecords.text(run, "state"));
                    if (state == BotRunState.QUEUED) records.updateRun(id, Map.of("wake_at", Instant.now().plus(LOOK_AGAIN)));
                    // A running run whose visit may be gone (its server stopped): look again once its hold could have run out.
                    if (state == BotRunState.RUNNING) records.updateRun(id, Map.of("wake_at", Instant.now().plus(LEASE).plus(LOOK_AGAIN)));
                });
                return null;
            });
            return JobContinuation.done();
        }
        try (BaobabLock held = lock.get(); Renewal ignored = new Renewal(held::renew)) {
            system(tenant, () -> {
                visit(tenant, id);
                return null;
            });
        }
        return JobContinuation.done();
    }

    private void visit(String tenant, String id) {
        BaobabDocument run = records.run(id).orElse(null);
        if (run == null) return;
        BotRunState state = BotRunState.of(BotRecords.text(run, "state"));
        if (state != BotRunState.QUEUED && state != BotRunState.WAITING && state != BotRunState.RUNNING) return;
        String name = records.botName(run);
        BotCatalog.Entry entry = catalog.find(name).orElse(null);
        if (entry == null) {
            end(tenant, run, null, BotOutcome.failed("Bot " + name + " is not installed on this server any more.", null), Map.of());
            return;
        }
        BaobabDocument bot = records.bot(name).orElse(null);
        String botState = bot == null ? "On" : BotRecords.text(bot, "state");
        if (!"On".equals(botState)) {
            end(tenant, run, entry, BotOutcome.queued("The bot is " + botState.toLowerCase() + ".", "bot:" + name, null), Map.of());
            return;
        }
        var hold = holds.anyOf(List.of(entry.name()));
        if (hold.isPresent()) {
            end(tenant, run, entry, BotOutcome.parked("Held: " + hold.get().reason(), "hold:" + hold.get().target(), hold.get().until()), Map.of());
            return;
        }
        String runAs = bot == null ? "" : BotRecords.text(bot, "run_as");
        if (runAs.isBlank()) {
            end(tenant, run, entry, BotOutcome.needsChecking("Pick the user the bot runs as on its Bot record, then Try again.", null), Map.of());
            return;
        }
        int atOnce = Math.max(1, Math.min(100, BotRecords.number(bot, "runs_at_once", 1)));
        Optional<BaobabPermit> place = Baobab.locks().tryPermit("bot." + name, atOnce, LEASE);
        if (place.isEmpty()) {
            end(tenant, run, entry, BotOutcome.queued("Waiting for a turn: " + atOnce + " at once.", "turn", Instant.now().plus(NO_PLACE)), Map.of());
            return;
        }
        try (BaobabPermit held = place.get(); Renewal ignored = new Renewal(held::renew)) {
            Map<String, Object> starting = new HashMap<>();
            starting.put("state", BotRunState.RUNNING.label());
            starting.put("reason", null);
            starting.put("waiting_for", null);
            starting.put("wake_at", null);
            starting.put("run_as", runAs);
            starting.put("visits", BotRecords.number(run, "visits", 0) + 1);
            if (run.fieldValue("started_at") == null) starting.put("started_at", Instant.now());
            BaobabDocument running = records.updateRun(id, starting);
            BotRun.Settings settings = new BotRun.Settings(blank(BotRecords.text(bot, "browser")),
                    !"0".equals(BotRecords.text(bot, "headless")) && !"false".equals(BotRecords.text(bot, "headless")));
            BotRunContext context = new BotRunContext(tenant, running, entry, runAs, settings, records, bots, holds, catalog);
            BotOutcome outcome = TenantContext.callAs(new TenantExecution(tenant, runAs, Set.of(), false), () -> context.execute(entry.bot()));
            end(tenant, records.run(id).orElse(running), entry, outcome, context.result());
        }
    }

    /** Saves how the visit ended, wakes runs waiting for this one, and counts failures toward pausing the bot. */
    private void end(String tenant, BaobabDocument run, BotCatalog.Entry entry, BotOutcome outcome, Map<String, Object> result) {
        String id = run.getName();
        Map<String, Object> values = new HashMap<>();
        values.put("state", outcome.state().label());
        values.put("reason", outcome.reason());
        values.put("waiting_for", outcome.waitingFor());
        values.put("wake_at", outcome.wakeAt());
        Map<String, Object> signals = BotRecords.map(run, "signals");
        if (outcome.state() == BotRunState.PAUSED) signals.remove(BotRunContext.PAUSE);
        if (outcome.state() == BotRunState.STOPPED || outcome.state().finished()) signals.remove(BotRunContext.STOP);
        values.put("signals", BotRecords.json(signals, BotRunContext.MAX_JSON, "Signals"));
        if (outcome.tryLater()) values.put("try_laters", BotRecords.number(run, "try_laters", 0) + 1);
        if (outcome.state() == BotRunState.DONE) values.put("result", BotRecords.json(result, BotRunContext.MAX_JSON, "The result"));
        if (outcome.state().finished()) values.put("finished_at", Instant.now());
        records.updateRun(id, values);
        if (outcome.error() != null) logFailure(run, outcome);
        boolean settled = outcome.state().finished() || outcome.state() == BotRunState.NEEDS_CHECKING;
        if (settled) bots.wakeWaiters(tenant, id);
        if (settled) finishProgress(run, outcome);
        if (entry != null && settled) countFailures(entry.name(), outcome.state() == BotRunState.FAILED || outcome.state() == BotRunState.NEEDS_CHECKING);
    }

    /** Closes the run's line in its starter's top bar, if it reported progress. */
    private static void finishProgress(BaobabDocument run, BotOutcome outcome) {
        String watcher = BotRunContext.watcherOf(run, BotRecords.text(run, "parent_run").isBlank() ? null : "parent");
        if (watcher == null) return;
        var shown = Baobab.progress(BotRunContext.progressKey(run.getName())).shownTo(watcher);
        if (shown.read().isEmpty()) return;
        if (outcome.state() == BotRunState.DONE) shown.finish(BotRecords.text(run, "bot") + " done");
        else shown.fail(BotRecords.text(run, "bot") + ": " + outcome.state().label());
    }

    private void countFailures(String name, boolean failed) {
        BaobabDocument bot = records.bot(name).orElse(null);
        if (bot == null) return;
        int before = BotRecords.number(bot, "failures_in_a_row", 0);
        int now = failed ? before + 1 : 0;
        if (now == before) return;
        Map<String, Object> values = new HashMap<>();
        values.put("failures_in_a_row", now);
        int limit = BotRecords.number(bot, "pause_after_failures", 5);
        if (failed && limit > 0 && now >= limit && "On".equals(BotRecords.text(bot, "state"))) values.put("state", "Paused");
        records.updateBot(name, values);
    }

    private void logFailure(BaobabDocument run, BotOutcome outcome) {
        try {
            exceptions.log(BaobabExceptionLogger.ExceptionLogCommand.builder("Bot run " + run.getName() + " of " + records.botName(run))
                    .source("bot")
                    .throwable(outcome.error())
                    .referenceType(BotRecords.RUN)
                    .referenceId(run.getId())
                    .message(outcome.reason())
                    .build());
        } catch (RuntimeException ignored) {
            // The run keeps its reason; the log is extra.
        }
    }

    /** A bot turned back on: its runs that waited for it are looked at now. */
    @BaobabHook(resource = BotRecords.BOT, event = HookEvent.AFTER_SAVE)
    public void botTurnedOn(HookContext context) {
        BaobabDocument bot = context.document();
        if (bot == null || !"On".equals(BotRecords.text(bot, "state"))) return;
        BaobabDocument before = context.oldDocument();
        if (before != null && "On".equals(BotRecords.text(before, "state"))) return;
        String tenant = TenantContext.requireTenantId();
        system(tenant, () -> {
            for (BaobabDocument waiting : records.waitingForAny("bot:" + bot.getName(), 500)) {
                records.updateRun(waiting.getName(), Map.of("wake_at", Instant.now()));
            }
            return null;
        });
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static <T> T system(String tenant, Supplier<T> work) {
        return BotService.system(tenant, work);
    }

    /** Renews a lease every third of it on a virtual thread until closed, so a live visit keeps what it holds. */
    private static final class Renewal implements AutoCloseable {
        private final Thread renewer;

        Renewal(BooleanSupplier renew) {
            long every = LEASE.toMillis() / 3;
            renewer = Thread.ofVirtual().name("baobab-bot-lease").start(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        Thread.sleep(every);
                    } catch (InterruptedException stop) {
                        return;
                    }
                    if (!renew.getAsBoolean()) return;
                }
            });
        }

        @Override
        public void close() {
            renewer.interrupt();
        }
    }
}
