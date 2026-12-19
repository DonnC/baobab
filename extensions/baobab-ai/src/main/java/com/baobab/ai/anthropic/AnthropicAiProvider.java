package com.baobab.ai.anthropic;

import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.OutputConfig;
import com.baobab.ai.ProviderFailures;
import com.baobab.core.ai.BaobabAiConnection;
import com.baobab.core.ai.BaobabAiModel;
import com.baobab.core.ai.BaobabAiModelOptions;
import com.baobab.core.ai.BaobabAiProvider;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.anthropic.AnthropicCacheOptions;
import org.springframework.ai.anthropic.AnthropicCacheStrategy;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Claude, through Spring AI's {@link AnthropicChatModel}. The instructions, the tools and the conversation so far are
 * cached by Anthropic, so a follow-up question and each step of a tool loop are charged little for them. Thinking is
 * left to the model's default; choose Default effort in AI Settings for a model without effort control.
 */
@Component
public class AnthropicAiProvider implements BaobabAiProvider {

    public static final String ID = "anthropic";
    private static final String NAME = "Anthropic";
    private static final int MAX_MODELS = 200;
    private static final Duration TIMEOUT = Duration.ofMinutes(10);

    private final ObjectProvider<ObservationRegistry> observations;

    public AnthropicAiProvider(ObjectProvider<ObservationRegistry> observations) {
        this.observations = observations;
    }

    @Override
    public String id() { return ID; }

    @Override
    public String label() { return "Anthropic (Claude)"; }

    @Override
    public List<BaobabAiModel> models(BaobabAiConnection connection) {
        try {
            return build(connection, AnthropicChatOptions.builder()).getAnthropicClient().models().list().autoPager().stream()
                    .limit(MAX_MODELS).map(model -> new BaobabAiModel(model.id(), model.displayName())).toList();
        } catch (AnthropicException failure) {
            throw explain(failure);
        }
    }

    @Override
    public ChatModel chatModel(BaobabAiConnection connection, BaobabAiModelOptions options) {
        AnthropicChatOptions.Builder settings = AnthropicChatOptions.builder()
                .model(options.model())
                .maxTokens(options.maxOutputTokens())
                .cacheOptions(AnthropicCacheOptions.builder()
                        .strategy(AnthropicCacheStrategy.CONVERSATION_HISTORY)
                        // What changes with each question is a system message of its own, after the cached one.
                        .multiBlockSystemCaching(true)
                        .cacheToolResults(true)
                        .build());
        if (options.effort() != null) {
            settings.effort(OutputConfig.Effort.of(options.effort()));
        }
        return build(connection, settings);
    }

    private AnthropicChatModel build(BaobabAiConnection connection, AnthropicChatOptions.Builder options) {
        options.apiKey(connection.apiKey()).timeout(TIMEOUT);
        if (connection.baseUrl() != null && !connection.baseUrl().isBlank()) {
            options.baseUrl(connection.baseUrl());
        }
        return AnthropicChatModel.builder().options(options.build())
                .observationRegistry(observations.getIfAvailable(() -> ObservationRegistry.NOOP)).build();
    }

    @Override
    public RuntimeException explain(RuntimeException failure) {
        AnthropicServiceException answered = ProviderFailures.find(failure, AnthropicServiceException.class);
        if (answered != null) {
            return ProviderFailures.answered(NAME, answered.statusCode(), answered.apiMessage().orElse(null), failure);
        }
        return ProviderFailures.find(failure, AnthropicException.class) != null
                ? ProviderFailures.unreachable(NAME, failure) : failure;
    }
}
