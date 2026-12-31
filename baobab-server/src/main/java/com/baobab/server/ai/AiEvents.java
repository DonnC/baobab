package com.baobab.server.ai;

import java.util.Map;

/** What the assistant tells Desk while it works; sent as server-sent events by {@link AiController}. */
public interface AiEvents {
    /** The conversation this answer belongs to (sent first, so a new chat learns its id). */
    void conversation(String id, String title);

    /** More answer text. */
    void text(String delta);

    /** A tool ran without asking, such as a knowledge search. */
    void activity(String tool, String summary);

    /** A tool call waits for the user's decision: call_id, tool, kind, summary, document_type, changes. */
    void approval(Map<String, Object> approval);

    /** Replace the answer text streamed so far with {@code text}, because the guard withheld it. */
    void redact(String text);

    /** Suggested values for the open record: id, which marks it applied later, values, each field's label, and the reason. */
    void proposal(Map<String, Object> proposal);

    /** The answer finished, or stopped to wait for approvals ({@code waiting}). */
    void done(Map<String, Object> usage, boolean waiting);

    /** The answer failed; {@code code} is an error code such as BB-60. */
    void error(String code, String message);

    /**
     * Whether the person stopped the answer or went away (closed the chat, the tab or the connection). Once true, no
     * further model step or tool starts; one already running finishes.
     */
    default boolean stopped() { return false; }
}
