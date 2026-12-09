package com.baobab.core.ai;

import java.util.List;

/**
 * One call to a model.
 *
 * @param connection     provider, key and endpoint
 * @param model          model id from AI Settings
 * @param effort         {@code low}, {@code medium} or {@code high}; providers map it to their own control
 * @param maxOutputTokens upper bound for the reply
 * @param instructions   the stable system prompt (primer, knowledge index, rules). It is identical for every
 *                       question in a workspace, so providers should mark it for prompt caching.
 * @param turnContext    per-question context (current record, date, user); providers send it after the cached
 *                       part, for example as a system message, so the cache is kept. May be null.
 * @param messages       the conversation so far, oldest first
 * @param tools          tools the model may call, in a stable order
 */
public record BaobabAiRequest(BaobabAiConnection connection, String model, String effort, int maxOutputTokens,
                              String instructions, String turnContext, List<BaobabAiMessage> messages,
                              List<BaobabAiToolSpec> tools) {
}
