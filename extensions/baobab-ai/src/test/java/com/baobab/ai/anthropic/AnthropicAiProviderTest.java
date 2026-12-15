package com.baobab.ai.anthropic;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.Message;
import com.baobab.core.ai.BaobabAiConnection;
import com.baobab.core.ai.BaobabAiMessage;
import com.baobab.core.ai.BaobabAiRequest;
import com.baobab.core.ai.BaobabAiResponse;
import com.baobab.core.ai.BaobabAiToolSpec;
import com.baobab.core.utils.BaobabJsonUtils;
import tools.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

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
}
