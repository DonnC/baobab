package com.baobab.ai.anthropic;

import com.baobab.ai.ModelServer;
import com.baobab.core.ai.BaobabAiConnection;
import com.baobab.core.ai.BaobabAiModelOptions;
import com.baobab.core.exception.BaobabAiException;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.MessageAggregator;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class AnthropicAiProviderTest {

    private static final String THINK_AND_CALL = """
            event: message_start
            data: {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":10,"output_tokens":1,"cache_creation_input_tokens":100,"cache_read_input_tokens":1000}}}

            event: content_block_start
            data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Look it up."}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig-1"}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":0}

            event: content_block_start
            data: {"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Let me "}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"check."}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":1}

            event: content_block_start
            data: {"type":"content_block_start","index":2,"content_block":{"type":"tool_use","id":"call-2","name":"count_records","input":{}}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{\\"document_type\\":\\"Customer\\"}"}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":2}

            event: message_delta
            data: {"type":"message_delta","delta":{"stop_reason":"tool_use","stop_sequence":null},"usage":{"output_tokens":20}}

            event: message_stop
            data: {"type":"message_stop"}

            """;

    private final AnthropicAiProvider provider = new AnthropicAiProvider(
            new StaticListableBeanFactory().getBeanProvider(ObservationRegistry.class));

    @BeforeAll
    static void json() { ModelServer.json(); }

    @Test
    void theInstructionsAreCachedAndThinkingIsSentBack() throws Exception {
        try (ModelServer server = new ModelServer(200, THINK_AND_CALL)) {
            ChatModel model = model(server, "high");
            AtomicReference<ChatResponse> whole = new AtomicReference<>();
            List<ChatResponse> pieces = new MessageAggregator().aggregate(model.stream(ModelServer.conversation(model)), whole::set)
                    .collectList().block();

            assertThat(pieces).extracting(piece -> piece.getResult() == null ? null : piece.getResult().getOutput().getText())
                    .contains("Let me ", "check.");
            AssistantMessage reply = whole.get().getResult().getOutput();
            assertThat(reply.getText()).isEqualTo("Let me check.");
            assertThat(reply.getToolCalls()).singleElement().satisfies(call -> {
                assertThat(call.name()).isEqualTo("count_records");
                assertThat(call.arguments()).contains("Customer");
            });
            assertThat(pieces).anySatisfy(piece -> {
                assertThat(piece.getMetadata().getUsage().getPromptTokens()).isEqualTo(1110);
                assertThat(piece.getMetadata().getUsage().getCacheReadInputTokens()).isEqualTo(1000);
            });
            assertThat(server.headers.getFirst().toString()).contains("test-key");

            // The signed thinking goes back with the call it led to, or the model refuses the conversation.
            ReasoningPart thinking = (ReasoningPart) reply.getParts().stream().filter(ReasoningPart.class::isInstance).findFirst().orElseThrow();
            model.stream(ModelServer.conversation(model, thinking)).blockLast();
            JsonNode body = server.bodies.getLast();
            assertThat(body.at("/system/0/text").asString()).isEqualTo("You are the Baobab assistant.");
            assertThat(body.at("/system/0/cache_control/type").asString()).isEqualTo("ephemeral");
            assertThat(body.at("/system/1/text").asString()).isEqualTo("Today is 2026-12-09.");
            assertThat(body.at("/system/1/cache_control").isMissingNode()).isTrue();
            assertThat(body.at("/output_config/effort").asString()).isEqualTo("high");
            assertThat(body.at("/tools/0/input_schema/required/0").asString()).isEqualTo("document_type");
            assertThat(body.at("/messages/1/content/0/type").asString()).isEqualTo("thinking");
            assertThat(body.at("/messages/1/content/0/signature").asString()).isEqualTo("sig-1");
            assertThat(body.at("/messages/1/content/1/input/document_type").asString()).isEqualTo("Customer");
            assertThat(body.at("/messages/2/content/0/tool_use_id").asString()).isEqualTo("call-1");
        }
    }

    @Test
    void aRefusedKeyIsExplainedWithoutShowingIt() throws Exception {
        try (ModelServer server = new ModelServer(401, "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}")) {
            ChatModel model = model(server, null);
            RuntimeException failure = Assertions.assertThrows(RuntimeException.class,
                    () -> model.stream(ModelServer.conversation(model)).blockLast());
            assertThat(provider.explain(failure)).isInstanceOfSatisfying(BaobabAiException.class, explained -> {
                assertThat(explained.getReason()).isEqualTo(BaobabAiException.Reason.PROVIDER_AUTHENTICATION);
                assertThat(explained.getMessage()).doesNotContain("test-key");
            });
            assertThat(server.bodies.getFirst().has("output_config")).isFalse();
        }
    }

    private ChatModel model(ModelServer server, String effort) {
        return provider.chatModel(new BaobabAiConnection(AnthropicAiProvider.ID, "test-key", server.url()),
                new BaobabAiModelOptions("claude-opus-5-5", effort, 1000));
    }
}
