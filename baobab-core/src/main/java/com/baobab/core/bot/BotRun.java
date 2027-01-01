package com.baobab.core.bot;

import com.baobab.core.document.BaobabDocument;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The run a bot's code is working on. Everything it does through Baobab ({@code Baobab.save}, notifications, files,
 * workflows) runs as the Bot's "Run as" user, with that user's permissions.
 *
 * <h2>Steps</h2>
 * A step is a checkpoint. It is written to the run's steps when it starts and when it ends. On a later visit, a step
 * that finished returns its saved result without running again. A step that was interrupted (the server stopped) runs
 * its check: an answer counts as done; without a check or an answer, the run goes to Needs checking, because the step may
 * have half-done something on the other system.
 *
 * <pre>
 * String accountNo = run.step("open account",
 *         () -> bank.findAccount(request.getNationalId()),       // check: did it happen already?
 *         () -> bank.openAccount(request));                      // the work
 * </pre>
 *
 * Steps are told apart by name and by how many times that name came before in the visit, so a loop may repeat a name.
 * Code between steps runs again on every visit: keep it to reading and deciding.
 *
 * <h2>Other bots</h2>
 * {@link #start}, {@link #startAndWait} and {@link #startAll} are steps, so a restart never starts a child twice. A wait
 * is on that child's run, so a parent only ever gets its own child's answer.
 */
public interface BotRun {

    /** Work inside a step. May throw. */
    @FunctionalInterface
    interface Action<T> {
        T run() throws Exception;
    }

    /** Work inside a step that returns nothing. */
    @FunctionalInterface
    interface Task {
        void run() throws Exception;
    }

    // ---------------------------------------------------------------- facts

    /** The Bot Run's name. */
    String id();

    /** The bot's name. */
    String bot();

    /** The run that started this one, or null. */
    @Nullable String parent();

    /** The user the run acts as. */
    String user();

    /** The Bot's settings: browser, headless. */
    Settings settings();

    /** The Bot record's settings a bot's code may read. */
    record Settings(@Nullable String browser, boolean headless) {
    }

    // ---------------------------------------------------------------- what it was asked

    /** The record the run is about, read as the run's user, or null when it has none. */
    @Nullable BaobabDocument document();

    /** The record the run is about, as its class. */
    <T extends BaobabDocument> @Nullable T document(Class<T> type);

    /** What the starter passed. */
    Map<String, Object> input();

    /** One input value as {@code type}, converted like request JSON; null when absent. */
    <T> @Nullable T input(String key, Class<T> type);

    // ---------------------------------------------------------------- steps

    <T> @Nullable T step(String name, Action<T> action);

    /** A step with a check for after an interruption: a non-null answer counts as the step's result. */
    <T> @Nullable T step(String name, @Nullable Action<T> check, Action<T> action);

    /** A step tried up to {@code tries} times in this visit when it throws, waiting 1, 2, 4... seconds between. */
    <T> @Nullable T step(String name, int tries, @Nullable Action<T> check, Action<T> action);

    void step(String name, Task task);

    // ---------------------------------------------------------------- small values, progress, result, files

    /** Keeps a small value with the run, for long steps (page 14 of 40). */
    void remember(String key, Object value);

    <T> @Nullable T recall(String key, Class<T> type);

    /** For long loops instead of a step per item; shown on the run. */
    void progress(long done, long total);

    /** What callers get back. */
    void result(Map<String, Object> result);

    /** Keeps a small file with the run, such as a screenshot. Returns the File's name. */
    String attach(String fileName, byte[] content);

    /** Keeps a file with the run, streamed from disk, such as a browser download of any size. Returns the File's name. */
    String attach(String fileName, Path content);

    /** Keeps a file with the run, read from {@code content} to its end (not closed). Returns the File's name. */
    String attach(String fileName, InputStream content);

    // ---------------------------------------------------------------- waiting

    /** Waits for a named signal to this run ({@code Baobab.bots().signal(runId, name, data)}), at most {@code limit}. */
    BotSignal waitFor(String signal, Duration limit);

    // ---------------------------------------------------------------- other bots

    /** Starts another bot and carries on. Returns its run's id. */
    String start(String bot, @Nullable BaobabDocument record, Map<String, Object> input);

    /** Starts another bot and waits for its run to finish, at most {@code limit}. Never throws for the child's outcome. */
    BotRunView startAndWait(String bot, @Nullable BaobabDocument record, Duration limit, Map<String, Object> input);

    default BotRunView startAndWait(String bot, @Nullable BaobabDocument record, Duration limit) {
        return startAndWait(bot, record, limit, Map.of());
    }

    /** Starts one run of {@code bot} per record (at most 500). Returns their ids, in order. */
    List<String> startAll(String bot, List<? extends BaobabDocument> records, Map<String, Object> input);

    /** Waits for all of them, at most {@code limit}; answers in the same order. */
    List<BotRunView> waitForAll(List<String> runs, Duration limit);

    // ---------------------------------------------------------------- targets and resources

    /** Holds a bot or a resource by name: runs of that bot, or runs that opened that resource, wait before their next step until it ends. */
    void hold(String target, Duration time, String reason);

    /** The {@link BotResource} with this name, opened or reused. It waits first if the resource is held. */
    <T> T resource(String name);

    // ---------------------------------------------------------------- ending without throwing

    /** Ends the run as Needs checking with {@code reason}. Code after it does not run. */
    void needsPerson(String reason);

    /** Ends the run as Failed with {@code reason}. Code after it does not run. */
    void fail(String reason);
}
