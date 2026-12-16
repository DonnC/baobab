package com.baobab.ai.openai;

import com.baobab.ai.ProviderFailures;
import com.baobab.core.ai.BaobabAiConnection;
import com.baobab.core.ai.BaobabAiModel;
import com.baobab.core.ai.BaobabAiModelOptions;
import com.baobab.core.ai.BaobabAiProvider;
import com.openai.client.OpenAIClient;
import com.openai.errors.OpenAIException;
import com.openai.errors.OpenAIServiceException;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.ai.openai.setup.OpenAiSetup;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;
import java.util.List;

/**
 * OpenAI through its Responses API, and any server that speaks the Chat Completions API: Google Gemini's OpenAI
 * endpoint ({@code https://generativelanguage.googleapis.com/v1beta/openai}), Ollama
 * ({@code http://localhost:11434/v1}), Mistral, Groq and other gateways. Both are Spring AI's models.
 *
 * <p>The key is optional, because local servers need none. Effort is sent only when AI Settings names one, since
 * models without reasoning refuse it.</p>
 */
@Component
public class OpenAiCompatibleProvider implements BaobabAiProvider {

    public static final String ID = "openai-compatible";
    private static final String NAME = "The model server";
    private static final String OPENAI = "https://api.openai.com/v1";
    private static final Duration TIMEOUT = Duration.ofMinutes(10);

    private final ObjectProvider<ObservationRegistry> observations;

    public OpenAiCompatibleProvider(ObjectProvider<ObservationRegistry> observations) {
        this.observations = observations;
    }

    @Override
    public String id() { return ID; }

    @Override
    public String label() { return "OpenAI-compatible (OpenAI, Gemini, Ollama)"; }

    @Override
    public boolean requiresApiKey() { return false; }

    @Override
    public List<BaobabAiModel> models(BaobabAiConnection connection) {
        OpenAIClient client = OpenAiSetup.setupSyncClient(baseUrl(connection), key(connection), null, null, null, null, false,
                false, null, Duration.ofSeconds(30), 1, null, null, ObservationRegistry.NOOP, null, List.of());
        try {
            return client.models().list().data().stream().map(model -> new BaobabAiModel(model.id(), model.id())).toList();
        } catch (OpenAIException failure) {
            throw explain(failure);
        } finally {
            client.close();
        }
    }

    @Override
    public ChatModel chatModel(BaobabAiConnection connection, BaobabAiModelOptions options) {
        ObservationRegistry registry = observations.getIfAvailable(() -> ObservationRegistry.NOOP);
        if ("api.openai.com".equalsIgnoreCase(URI.create(baseUrl(connection)).getHost())) {
            // Only here may OpenAI's reasoning models think and use tools in the same answer.
            return OpenAiResponsesChatModel.builder().observationRegistry(registry).options(OpenAiResponsesChatOptions.builder()
                    .baseUrl(baseUrl(connection)).apiKey(key(connection)).timeout(TIMEOUT)
                    .model(options.model()).maxOutputTokens(options.maxOutputTokens()).reasoningEffort(options.effort())
                    .build()).build();
        }
        return OpenAiChatModel.builder().observationRegistry(registry).options(OpenAiChatOptions.builder()
                .baseUrl(baseUrl(connection)).apiKey(key(connection)).timeout(TIMEOUT)
                .model(options.model()).maxTokens(options.maxOutputTokens()).reasoningEffort(options.effort())
                .streamUsage(true).build()).build();
    }

    @Override
    public RuntimeException explain(RuntimeException failure) {
        OpenAIServiceException answered = ProviderFailures.find(failure, OpenAIServiceException.class);
        if (answered != null) {
            String detail = answered.getMessage();
            if (detail != null && detail.contains("reasoning")) {
                detail += " Set Effort to Default in AI Settings if this model has no effort control.";
            }
            return ProviderFailures.answered(NAME, answered.statusCode(), detail, failure);
        }
        return ProviderFailures.find(failure, OpenAIException.class) != null ? ProviderFailures.unreachable(NAME, failure) : failure;
    }

    private static String baseUrl(BaobabAiConnection connection) {
        String base = connection.baseUrl() == null || connection.baseUrl().isBlank() ? OPENAI : connection.baseUrl().trim();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    /** Spring AI reads an empty key as "send none"; null would make it look in the environment. */
    private static String key(BaobabAiConnection connection) {
        return connection.apiKey() == null ? "" : connection.apiKey().trim();
    }
}
