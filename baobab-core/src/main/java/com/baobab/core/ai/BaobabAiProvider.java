package com.baobab.core.ai;

import org.springframework.ai.chat.model.ChatModel;

import java.util.List;

/**
 * A model provider administrators can choose in AI Settings: any Spring AI {@link ChatModel}, built from the
 * workspace's connection. Implement it as a Spring bean; Baobab ships Anthropic and OpenAI-compatible providers.
 *
 * <pre>{@code
 * @Component
 * class MistralProvider implements BaobabAiProvider {
 *     public String id() { return "mistral"; }
 *     public String label() { return "Mistral"; }
 *     public List<BaobabAiModel> models(BaobabAiConnection connection) { ... }
 *     public ChatModel chatModel(BaobabAiConnection connection, BaobabAiModelOptions options) {
 *         return MistralAiChatModel.builder()...build();
 *     }
 * }
 * }</pre>
 */
public interface BaobabAiProvider {

    /** The stable name stored in AI Settings, such as {@code anthropic}. */
    String id();

    String label();

    /** Local servers such as Ollama need no key. */
    default boolean requiresApiKey() { return true; }

    /** The models this connection can use; also how AI Settings checks that the key and address work. */
    List<BaobabAiModel> models(BaobabAiConnection connection);

    /** A model whose default options are {@code options}. Baobab keeps and reuses it, so it must be safe to share. */
    ChatModel chatModel(BaobabAiConnection connection, BaobabAiModelOptions options);

    /** Says what went wrong in words a user can act on. Never include the key. */
    default RuntimeException explain(RuntimeException failure) { return failure; }
}
