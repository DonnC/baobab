package com.baobab.core.ai;

import java.util.List;
import java.util.function.Consumer;

/**
 * A model API the assistant can use, registered as a Spring bean. Implementations translate the provider-neutral
 * {@link BaobabAiRequest} to their API, stream text back through {@code onText}, and return the complete reply.
 *
 * <p>Providers hold no state between calls: settings, including the API key, arrive with every request. They must
 * not log message content or the key, and should wrap SDK failures in
 * {@link com.baobab.core.exception.BaobabAiException} with the matching reason.</p>
 */
public interface BaobabAiProvider {

    /** Stable id stored in AI Settings, such as {@code anthropic} or {@code openai-compatible}. */
    String id();

    /** Human label for Desk. */
    String label();

    /** Whether this provider needs an API key (a local model server usually does not). */
    default boolean requiresApiKey() { return true; }

    /** Models the key can use, newest or most capable first when the API says so. */
    List<BaobabAiModel> models(BaobabAiConnection connection);

    /**
     * Sends one request and streams the reply. Called again by the assistant after it has run the tools the reply
     * asked for, with their results appended to {@link BaobabAiRequest#messages()}.
     *
     * @param onText receives text as it is generated; may be called many times
     * @return the whole reply: text and tool calls in order, why it stopped, and token usage
     */
    BaobabAiResponse send(BaobabAiRequest request, Consumer<String> onText);
}
