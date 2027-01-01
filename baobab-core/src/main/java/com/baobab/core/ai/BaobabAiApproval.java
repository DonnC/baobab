package com.baobab.core.ai;

import java.util.Map;

/**
 * Whether the user must allow a tool call before it runs. The server enforces this: a call that needs approval is
 * parked, shown to the user with {@link #summary()}, and runs only after the user allows that exact call.
 *
 * @param kind         how the call is approved
 * @param documentType for {@link Kind#READ}, the document type read; "Allow for this chat" is remembered per type
 * @param summary      one line for the approval card, such as "Update Task T-0042"
 * @param changes      for writes, the values that would change, shown before/after; may be empty
 * @param pinned       input values the server fixes when the card is made, such as the step the user is shown; they
 *                     replace whatever the model sends when the allowed call runs, so the call does what the card said
 */
public record BaobabAiApproval(Kind kind, String documentType, String summary, Map<String, Object> changes,
                               Map<String, Object> pinned) {

    public BaobabAiApproval {
        changes = changes == null ? Map.of() : changes;
        pinned = pinned == null ? Map.of() : Map.copyOf(pinned);
    }

    public BaobabAiApproval(Kind kind, String documentType, String summary, Map<String, Object> changes) {
        this(kind, documentType, summary, changes, Map.of());
    }

    /** The same approval, with input values fixed when the card is made. */
    public BaobabAiApproval pinning(Map<String, Object> values) {
        return new BaobabAiApproval(kind, documentType, summary, changes, values);
    }

    public enum Kind {
        /** Runs without asking: knowledge, metadata and other lookups that reveal no record data. */
        NONE,
        /** Reads records; the user may allow it once or for the rest of the conversation for this document type. */
        READ,
        /** Changes data; asked every time. */
        WRITE,
        /** Runs a read-only SQL query; asked every time and needs the {@code run_sql} permission. */
        SQL
    }

    public static BaobabAiApproval none() { return new BaobabAiApproval(Kind.NONE, null, null, Map.of()); }
    /** Runs without asking; {@code summary} is what Desk shows in the chat, such as "Looked up leave balances". */
    public static BaobabAiApproval none(String summary) { return new BaobabAiApproval(Kind.NONE, null, summary, Map.of()); }
    public static BaobabAiApproval read(String documentType, String summary) { return new BaobabAiApproval(Kind.READ, documentType, summary, Map.of()); }
    public static BaobabAiApproval write(String documentType, String summary, Map<String, Object> changes) { return new BaobabAiApproval(Kind.WRITE, documentType, summary, changes); }
}
