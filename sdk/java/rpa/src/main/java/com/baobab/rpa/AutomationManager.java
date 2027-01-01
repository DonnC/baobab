package com.baobab.rpa;

import java.util.List;
import java.util.Map;

/**
 * The same management contract for native Baobab apps ({@code Baobab.bots()}) and independent Java applications
 * ({@link AutomationClient}). Any code can start a bot: a hook, a workflow action, a scheduled job, or a step of another
 * bot, in the same app or another one.
 *
 * <pre>{@code
 * // About a record; the same business key returns the same run, however often this runs.
 * Baobab.bots().start("supplier-onboarding", null, "supplier:" + name, Map.of(), StartOptions.about("Supplier", name));
 *
 * // From inside a bot step: another bot, as part of this run.
 * Baobab.bots().start("bank-details-check", null, "bank:" + name, Map.of(), StartOptions.childOf(context.runId()));
 *
 * // On a schedule, as a Scheduled Job administrators can pause or move: one run per slot, none while one is going.
 * {@literal @}BaobabJob(schedule = "0 0 6 * * MON-FRI", description = "Starts the stock count bot")
 * public void startStockCount(Map<String, Object> job) {
 *     if (!Baobab.bots().busy("stock-count"))
 *         Baobab.bots().start("stock-count", null, "schedule:" + job.get("scheduled_job") + ":" + job.get("scheduled_at"), Map.of());
 * }
 * }</pre>
 */
public interface AutomationManager {
    default Map<String, Object> start(String workflow, String version, String businessKey, Map<String, Object> input) {
        return start(workflow, version, businessKey, input, StartOptions.NONE);
    }
    /** Starts a run, optionally about a document or as part of another run. The same business key returns the same run. */
    Map<String, Object> start(String workflow, String version, String businessKey, Map<String, Object> input, StartOptions options);
    /** Bots by any part of their name, title, description or owning app, and by the document type they work on; either may be null. */
    List<Map<String, Object>> bots(String search, String document);
    Map<String, Object> get(String runId);
    /** Whether the bot has a run that has not finished: a scheduled start uses it to skip a slot while one is going. */
    boolean busy(String workflow);
    default RunStatus status(String runId) { return RunStatus.from(get(runId)); }
    Map<String, Object> pause(String runId);
    Map<String, Object> resume(String runId);
    Map<String, Object> stop(String runId);
    Map<String, Object> updateData(String runId, long expectedRevision, Map<String, Object> data);
}
