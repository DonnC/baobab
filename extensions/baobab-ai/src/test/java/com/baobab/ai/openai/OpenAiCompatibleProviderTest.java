package com.baobab.ai.openai;

import com.baobab.ai.ModelServer;
import com.baobab.core.ai.BaobabAiConnection;
import com.baobab.core.ai.BaobabAiModelOptions;
import com.baobab.core.exception.BaobabAiException;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.part.OpaquePayload;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.MessageAggregator;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiCompatibleProviderTest {

    private static final String CALL = """
            data: {"id":"1","object":"chat.completion.chunk","created":1,"model":"m","choices":[{"index":0,"delta":{"role":"assistant","content":"Let me "}}]}

            data: {"id":"1","object":"chat.completion.chunk","created":1,"model":"m","choices":[{"index":0,"delta":{"content":"check."}}]}

            data: {"id":"1","object":"chat.completion.chunk","created":1,"model":"m","choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"count_records","arguments":"{\\"document_"}}]}}]}

            data: {"id":"1","object":"chat.completion.chunk","created":1,"model":"m","choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"type\\":\\"Customer\\"}"}}]}}]}

            data: {"id":"1","object":"chat.completion.chunk","created":1,"model":"m","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

            data: {"id":"1","object":"chat.completion.chunk","created":1,"model":"m","choices":[],"usage":{"prompt_tokens":120,"completion_tokens":30,"total_tokens":150,"prompt_tokens_details":{"cached_tokens":100}}}

            data: [DONE]

            """;

    private final OpenAiCompatibleProvider provider = new OpenAiCompatibleProvider(
            new StaticListableBeanFactory().getBeanProvider(ObservationRegistry.class));

    @BeforeAll
    static void json() { ModelServer.json(); }

    @Test
    void aLocalServerStreamsTextAndToolCallsWithoutAKey() throws Exception {
        try (ModelServer server = new ModelServer(200, CALL)) {
            ChatModel model = model(server, null, null);
            AtomicReference<ChatResponse> whole = new AtomicReference<>();
            // Another provider's thinking is left out rather than sent to a server that cannot read it.
            ReasoningPart foreign = new ReasoningPart("secret thought", null, new OpaquePayload("anthropic", "signature", "sig"), Map.of());
            List<ChatResponse> pieces = new MessageAggregator().aggregate(model.stream(ModelServer.conversation(model, foreign)), whole::set)
                    .collectList().block();

            assertThat(whole.get().getResult().getOutput().getText()).isEqualTo("Let me check.");
            assertThat(whole.get().getResult().getOutput().getToolCalls()).singleElement().satisfies(call -> {
                assertThat(call.id()).isEqualTo("call_1");
                assertThat(call.arguments()).isEqualTo("{\"document_type\":\"Customer\"}");
            });
            assertThat(pieces).anySatisfy(piece -> {
                assertThat(piece.getMetadata().getUsage().getPromptTokens()).isEqualTo(120);
                assertThat(piece.getMetadata().getUsage().getCacheReadInputTokens()).isEqualTo(100);
            });
            assertThat(server.paths).containsExactly("/v1/chat/completions");
            assertThat(server.headers.getFirst().toString().toLowerCase()).doesNotContain("authorization=[bearer ");
            JsonNode body = server.bodies.getFirst();
            assertThat(body.path("max_tokens").asInt()).isEqualTo(4000);
            assertThat(body.has("reasoning_effort")).isFalse();
            assertThat(body.at("/messages/1/content").toString()).contains("Today is 2026-12-09.");
            assertThat(body.at("/messages/4/tool_call_id").asString()).isEqualTo("call-1");
            assertThat(body.toString()).doesNotContain("secret thought");
        }
    }

    @Test
    void aRefusedKeyIsExplainedWithoutShowingIt() throws Exception {
        try (ModelServer server = new ModelServer(401, "{\"error\":{\"message\":\"Incorrect API key provided.\"}}")) {
            assertThat(provider.explain(failure(model(server, "sk-test", null)))).isInstanceOfSatisfying(BaobabAiException.class, explained -> {
                assertThat(explained.getReason()).isEqualTo(BaobabAiException.Reason.PROVIDER_AUTHENTICATION);
                assertThat(explained.getMessage()).contains("Incorrect API key").doesNotContain("sk-test");
            });
            assertThat(server.headers.getFirst().toString()).contains("Bearer sk-test");
        }
    }

    @Test
    void aModelWithoutEffortControlSaysWhatToChange() throws Exception {
        try (ModelServer server = new ModelServer(400, "{\"error\":{\"message\":\"Unrecognized request argument: reasoning_effort\"}}")) {
            assertThat(provider.explain(failure(model(server, "sk-test", "high")))).hasMessageContaining("Set Effort to Default in AI Settings");
            assertThat(server.bodies.getFirst().path("reasoning_effort").asString()).isEqualTo("high");
        }
    }

    @Test
    void openAiItselfIsAskedThroughItsResponsesApi() {
        assertThat(provider.chatModel(new BaobabAiConnection(OpenAiCompatibleProvider.ID, "sk-test", null),
                new BaobabAiModelOptions("gpt-5", null, 4000))).isInstanceOf(OpenAiResponsesChatModel.class);
    }

    private static RuntimeException failure(ChatModel model) {
        return Assertions.assertThrows(RuntimeException.class,
                () -> model.stream(ModelServer.conversation(model)).blockLast());
    }

    private ChatModel model(ModelServer server, String key, String effort) {
        return provider.chatModel(new BaobabAiConnection(OpenAiCompatibleProvider.ID, key, server.url() + "/v1"),
                new BaobabAiModelOptions("llama3.1", effort, 4000));
    }
}
