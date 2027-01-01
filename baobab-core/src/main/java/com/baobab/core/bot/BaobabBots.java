package com.baobab.core.bot;

import com.baobab.core.document.BaobabDocument;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Bots from any code: a hook, a workflow action, a scheduled job, another bot. {@code Baobab.bots()}.
 *
 * <pre>
 * {@literal @}BaobabHook(resource = "AccountRequest", event = HookEvent.AFTER_SAVE)
 * public void whenApproved(AccountRequest request, HookContext context) {
 *     if (context.became(Stage::isApproved)) {
 *         Baobab.bots().start("account-creation", BotStart.about(request).key("account:" + request.getName()));
 *     }
 * }
 * </pre>
 *
 * A start inside a transaction waits for the commit, so a rolled-back save starts nothing. A start never throws because
 * of the bot's state: a Paused bot's run waits, an Off bot's run is saved as Not started. Starting needs the Bot's
 * {@code start} right; the controls need {@code operate}.
 */
public interface BaobabBots {

    /** Starts a run. Returns its id (or, with a key, the id of the unfinished run that has it). */
    String start(String bot, BotStart start);

    default String start(String bot) {
        return start(bot, BotStart.none());
    }

    default String start(String bot, BaobabDocument record) {
        return start(bot, BotStart.about(record));
    }

    default String start(String bot, BaobabDocument record, Map<String, Object> input) {
        return start(bot, BotStart.about(record).with(input));
    }

    /** One run per record, at most 500; more belongs in a background job that calls this in pages. */
    List<String> startEach(String bot, List<? extends BaobabDocument> records);

    /** Sends a named signal to a run waiting for it (or about to). */
    void signal(String run, String name, Map<String, Object> data);

    /** A run, if the caller may read it. */
    Optional<BotRunView> get(String run);

    void pause(String run);

    void resume(String run);

    /** Stops a run: it ends as Stopped after its current step. */
    void stop(String run);

    /** Runs a Failed, Needs checking or Not started run again from its first unfinished step. */
    void tryAgain(String run);

    /** Whether any run of the bot is unfinished. */
    boolean busy(String bot);

    /** Holds a bot or a resource by name: runs of that bot, or runs that opened that resource, wait before their next step. */
    void hold(String target, Duration time, String reason);

    /** Lifts a hold. */
    void release(String target);

    /** Holds in force. */
    List<BotHold> holds();
}
