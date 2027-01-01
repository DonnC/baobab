package com.baobab.core.bot;

/**
 * A bot's code. Baobab calls {@link #run} for each visit of a run, as the Bot's "Run as" user. A run may need several
 * visits (after a wait, a try-later or a restart); each visit calls {@code run} from the top, and steps that finished on
 * an earlier visit return their saved results without running again. Keep work that changes anything inside steps.
 */
public interface Bot {

    /** Does the work. Return normally when done; throw {@link BaobabBotException} to wait or ask for a person. */
    void run(BotRun run) throws Exception;

    /**
     * Called when a step fails for good, before the run stops: take your own evidence, such as a screenshot, with
     * {@link BotRun#attach}. Exceptions thrown here are logged and ignored.
     */
    default void onFailure(BotRun run, Exception error) {
    }
}
