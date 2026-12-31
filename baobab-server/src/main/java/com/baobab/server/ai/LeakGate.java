package com.baobab.server.ai;

import java.util.function.Consumer;

/**
 * Holds back the end of a streamed reply, so text that repeats the instructions is caught before it reaches the
 * browser rather than taken back after. Text is passed on only once it is {@link #HOLD} characters behind the newest,
 * and only while nothing so far repeats the instructions; from a repeat on, nothing more of that reply is sent. One
 * gate serves one model step: {@link #finish()} sends what is held when the step ends cleanly and starts again.
 */
final class LeakGate implements Consumer<String> {
    /** Held back: more than any stretch of instructions the check could see only in part. */
    static final int HOLD = 400;

    private final AiGuard guard;
    private final String instructions;
    private final Consumer<String> out;
    private final StringBuilder said = new StringBuilder();
    private int sent;
    private boolean leaked;

    LeakGate(AiGuard guard, String instructions, Consumer<String> out) {
        this.guard = guard;
        this.instructions = instructions;
        this.out = out;
    }

    @Override
    public void accept(String text) {
        said.append(text);
        if (leaked) return;
        // A repeat that this piece completes lies within the newest text, so only that is checked, not the whole reply.
        int from = Math.max(0, said.length() - text.length() - HOLD);
        if (guard.leaks(said.substring(from), instructions)) {
            leaked = true;
            return;
        }
        int upTo = said.length() - HOLD;
        if (upTo > sent) {
            out.accept(said.substring(sent, upTo));
            sent = upTo;
        }
    }

    /** The step ended: sends what was held unless the reply repeats the instructions, then starts again. */
    void finish() {
        if (!leaked && said.length() > sent && !guard.leaks(said.substring(Math.max(0, sent - HOLD)), instructions)) {
            out.accept(said.substring(sent));
        }
        said.setLength(0);
        sent = 0;
        leaked = false;
    }

    boolean leaked() {
        return leaked;
    }
}
