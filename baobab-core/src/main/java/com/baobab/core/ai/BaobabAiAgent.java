package com.baobab.core.ai;

import java.util.Set;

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

    /**
     * The tools this agent may use, by name, such as {@code "list_records"} or an app's {@code "task_summary"}. An agent
     * offers nothing else, so a tool an app adds later never widens it. Baobab's own assistant is the one agent that
     * offers every tool. {@code GET /api/ai/agents/{id}/tools} shows what an agent can use for the person asking.
     */
    default Set<String> tools() { return Set.of(); }

    /** Whether this agent may use {@code tool}: by default, whether {@link #tools()} names it. */
    default boolean offers(String tool) { return tools().contains(tool); }

    /** Whether the current user may chat with this agent here; everyone who may use the assistant by default. */
    default boolean available(BaobabAiToolContext context) { return true; }
}
