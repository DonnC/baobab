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

    /** Suggested values for the open record, with each field's label; {@code id} marks it applied later. */
    void proposal(String id, Map<String, Object> values, Map<String, String> labels, String reason);

    /** The answer finished, or stopped to wait for approvals ({@code waiting}). */
    void done(Map<String, Object> usage, boolean waiting);

    /** The answer failed; {@code code} is a stable error code such as ERR-AI-NOT_CONFIGURED. */
    void error(String code, String message);
}
