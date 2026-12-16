package com.baobab.ai.anthropic;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.Message;
import com.baobab.core.ai.BaobabAiConnection;
import com.baobab.core.ai.BaobabAiMessage;
import com.baobab.core.ai.BaobabAiRequest;
import com.baobab.core.ai.BaobabAiResponse;
import com.baobab.core.ai.BaobabAiToolSpec;
import com.baobab.core.utils.BaobabJsonUtils;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class AnthropicAiProviderTest {

    private final AnthropicAiProvider provider = new AnthropicAiProvider();

    @BeforeAll
    static void json() {
        new BaobabJsonUtils(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build());
    }

    @Test
    void requestsCacheTheInstructionsAndSendThinkingBack() throws Exception {
        BaobabAiMessage.ProviderState thinking = new BaobabAiMessage.ProviderState(AnthropicAiProvider.ID,
                "{\"type\":\"thinking\",\"thinking\":\"Look it up.\",\"signature\":\"sig-1\"}");
        BaobabAiRequest request = new BaobabAiRequest(new BaobabAiConnection("anthropic", "key", null), "claude-opus-5-5",
                "high", 16000, "You are the Baobab assistant.", "Today is 2026-12-09.",
                List.of(BaobabAiMessage.user("How many customers?"),
                        new BaobabAiMessage(BaobabAiMessage.Role.ASSISTANT, List.of(thinking,
                                new BaobabAiMessage.ProviderState("other", "{}"),
                                new BaobabAiMessage.ToolCall("call-1", "count_records", Map.of("document_type", "Customer")))),
                        new BaobabAiMessage(BaobabAiMessage.Role.USER, List.of(new BaobabAiMessage.ToolResult("call-1", "{\"count\":3}", false)))),
                List.of(new BaobabAiToolSpec("count_records", "Counts records.", Map.of("type", "object",
                        "properties", Map.of("document_type", Map.of("type", "string")), "required", List.of("document_type")))));

        JsonNode body = ObjectMappers.jsonMapper().valueToTree(provider.params(request)._body());

        assertThat(body.at("/system/0/text").asText()).isEqualTo("You are the Baobab assistant.");
        assertThat(body.at("/system/0/cache_control/type").asText()).isEqualTo("ephemeral");
        assertThat(body.at("/system/1/text").asText()).isEqualTo("Today is 2026-12-09.");
        assertThat(body.at("/system/1/cache_control").isMissingNode()).isTrue();
        assertThat(body.at("/cache_control/type").asText()).isEqualTo("ephemeral");
        assertThat(body.at("/output_config/effort").asText()).isEqualTo("high");
        assertThat(body.has("thinking")).isFalse();
        assertThat(body.at("/tools/0/eager_input_streaming").asBoolean()).isTrue();
        assertThat(body.at("/tools/0/input_schema/required/0").asText()).isEqualTo("document_type");
        assertThat(body.at("/messages/1/content")).hasSize(2);
        assertThat(body.at("/messages/1/content/0/type").asText()).isEqualTo("thinking");
        assertThat(body.at("/messages/1/content/0/signature").asText()).isEqualTo("sig-1");
        assertThat(body.at("/messages/1/content/1/input/document_type").asText()).isEqualTo("Customer");
        assertThat(body.at("/messages/2/content/0/tool_use_id").asText()).isEqualTo("call-1");
    }

    @Test
    void repliesKeepThinkingAsProviderStateAndReadToolInput() throws Exception {
        Message message = ObjectMappers.jsonMapper().readValue("""
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
                 "content":[{"type":"thinking","thinking":"","signature":"sig-2"},
                            {"type":"text","text":"Checking."},
                            {"type":"tool_use","id":"call-2","name":"search_records","input":{"document_type":"Customer","limit":5}}],
                 "stop_reason":"tool_use","stop_sequence":null,
                 "usage":{"input_tokens":10,"output_tokens":20,"cache_creation_input_tokens":100,"cache_read_input_tokens":1000}}
                """, Message.class);

        BaobabAiResponse response = AnthropicAiProvider.response(message);

        assertThat(response.stopReason()).isEqualTo(BaobabAiResponse.StopReason.TOOL_USE);
        assertThat(response.parts().get(0)).isInstanceOf(BaobabAiMessage.ProviderState.class);
        assertThat(((BaobabAiMessage.ProviderState) response.parts().get(0)).json()).contains("sig-2");
        assertThat(response.parts().get(1)).isEqualTo(new BaobabAiMessage.Text("Checking."));
        assertThat(response.toolCalls()).singleElement().satisfies(call -> {
            assertThat(call.name()).isEqualTo("search_records");
            assertThat(call.input()).containsEntry("document_type", "Customer").containsEntry("limit", 5);
        });
        assertThat(response.usage().inputTokens()).isEqualTo(1110);
        assertThat(response.usage().cachedInputTokens()).isEqualTo(1000);
        assertThat(response.usage().outputTokens()).isEqualTo(20);
    }

    @Test
    void aReplyStreamsOverHttp() throws Exception {
        String events = """
                event: message_start
                data: {"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":10,"output_tokens":1}}}

                event: content_block_start
                data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Three "}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"customers."}}

                event: content_block_stop
                data: {"type":"content_block_stop","index":0}

                event: message_delta
                data: {"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"output_tokens":5}}

                event: message_stop
                data: {"type":"message_stop"}

                """;
        List<String> keys = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/messages", exchange -> {
            keys.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            byte[] body = events.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            List<String> streamed = new ArrayList<>();
            BaobabAiResponse response = provider.send(new BaobabAiRequest(
                    new BaobabAiConnection("anthropic", "test-key", "http://127.0.0.1:" + server.getAddress().getPort()),
                    "claude-opus-5-5", null, 1000, "Be brief.", null, List.of(BaobabAiMessage.user("How many customers?")), List.of()),
                    streamed::add);

            assertThat(streamed).containsExactly("Three ", "customers.");
            assertThat(response.stopReason()).isEqualTo(BaobabAiResponse.StopReason.END);
            assertThat(keys).containsExactly("Bearer test-key");
        } finally {
            server.stop(0);
        }
    }
}
