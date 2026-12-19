package com.baobab.core.ai;

/**
 * A named assistant built from the plumbing Baobab already has: the same providers, tools, approvals, guardrails,
 * audit and conversations, with its own guidance and a chosen set of tools. Baobab's own assistant is the agent
 * {@value #DEFAULT}.
 *
 * <p>Apps add agents as Spring beans, or many at once through a {@link BaobabAiAgentCatalog}, for example agents
 * that administrators define as records. An agent never gets more than the engine allows: its guidance sits below
 * Baobab's rules and cannot override them, it acts as the signed-in user, and every data action still asks.</p>
 *
 * <pre>{@code
 * @Component
 * class ClaimsAgent implements BaobabAiAgent {
 *     public String id() { return "claims"; }
 *     public String label() { return "Claims helper"; }
 *     public String description() { return "Answers questions about insurance claims."; }
 *     public String instructions() { return "Focus on Claim records. Quote the claim number in every answer."; }
 *     public boolean offers(String tool) { return !tool.equals("run_sql_query"); }
 * }
 * }</pre>
 */
public interface BaobabAiAgent {
    /** The id of Baobab's own assistant, used when a chat names no agent. */
    String DEFAULT = "assistant";

    /** Stable id, stored on each conversation: lower-case letters, digits, dots, dashes and underscores. */
    String id();

    /** Shown in Desk. */
    String label();

    /** One sentence on what it is for. */
    default String description() { return ""; }

    /** Guidance added to every request, below Baobab's rules; empty for none. */
    default String instructions() { return ""; }

    /** Whether this agent offers {@code tool} (a {@link BaobabAiTool#name()}); every tool by default. */
    default boolean offers(String tool) { return true; }

    /** Whether the current user may chat with this agent here; everyone who may use the assistant by default. */
    default boolean available(BaobabAiToolContext context) { return true; }
}
