package com.baobab.ai.openai;

import com.baobab.core.ai.BaobabAiConnection;
import com.baobab.core.ai.BaobabAiMessage;
import com.baobab.core.ai.BaobabAiRequest;
import com.baobab.core.ai.BaobabAiResponse;
import com.baobab.core.ai.BaobabAiToolSpec;
import com.baobab.core.exception.BaobabAiException;
import com.baobab.core.utils.BaobabJsonUtils;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenAiCompatibleProviderTest {

    private final OpenAiCompatibleProvider provider = new OpenAiCompatibleProvider();
    private HttpServer server;

    @BeforeAll
    static void json() {
        new BaobabJsonUtils(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build());
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void streamsTextAndCollectsToolCallsFromALocalServer() throws Exception {
        AtomicReference<String> sent = new AtomicReference<>();
        AtomicReference<String> auth = new AtomicReference<>();
        String base = serve(200, """
                data: {"choices":[{"index":0,"delta":{"role":"assistant","content":"Let me "}}]}

                data: {"choices":[{"index":0,"delta":{"content":"check."}}]}

                data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"count_records","arguments":"{\\"document_"}}]}}]}

                data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"type\\":\\"Customer\\"}"}}]}}]}

                data: {"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

                data: {"choices":[],"usage":{"prompt_tokens":120,"completion_tokens":30,"prompt_tokens_details":{"cached_tokens":100}}}

                data: [DONE]

                """, sent, auth);
        StringBuilder streamed = new StringBuilder();

        BaobabAiResponse response = provider.send(request(base, null), streamed::append);

        assertThat(streamed).hasToString("Let me check.");
        assertThat(response.stopReason()).isEqualTo(BaobabAiResponse.StopReason.TOOL_USE);
        assertThat(response.toolCalls()).singleElement().satisfies(call -> {
            assertThat(call.id()).isEqualTo("call_1");
            assertThat(call.input()).containsEntry("document_type", "Customer");
        });
        assertThat(response.usage()).isEqualTo(new com.baobab.core.ai.BaobabAiUsage(120, 30, 100));
        assertThat(auth.get()).isNull();

        Map<String, Object> body = BaobabJsonUtils.toMap(sent.get());
        assertThat(body).containsEntry("max_tokens", 4000).doesNotContainKey("max_completion_tokens").doesNotContainKey("reasoning_effort");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> messages = (List<Map<String, Object>>) body.get("messages");
        assertThat(messages).hasSize(5);
        assertThat(messages.get(1)).containsEntry("role", "system").containsEntry("content", "Today is Wednesday.");
        assertThat(messages.get(3)).containsKey("tool_calls");
        assertThat(messages.get(4)).containsEntry("role", "tool").containsEntry("tool_call_id", "call_0");
    }

    @Test
    void sendsTheKeyAndTranslatesFailures() throws Exception {
        AtomicReference<String> auth = new AtomicReference<>();
        String base = serve(401, "{\"error\":{\"message\":\"Incorrect API key provided.\"}}", new AtomicReference<>(), auth);

        assertThatThrownBy(() -> provider.send(request(base, "sk-test"), text -> {}))
                .isInstanceOfSatisfying(BaobabAiException.class, failure -> {
                    assertThat(failure.getReason()).isEqualTo(BaobabAiException.Reason.PROVIDER_AUTHENTICATION);
                    assertThat(failure.getMessage()).contains("Incorrect API key").doesNotContain("sk-test");
                });
        assertThat(auth.get()).isEqualTo("Bearer sk-test");
    }

    @Test
    void triesNoneThenNoEffortWhenTheModelRefusesItAndRemembers() throws Exception {
        java.util.List<String> bodies = new java.util.concurrent.CopyOnWriteArrayList<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            String sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            bodies.add(sent);
            // Like gpt-6-luna: refuses any effort but "none" with tools, and reasons by default when none is sent.
            boolean refuse = !sent.contains("\"reasoning_effort\":\"none\"");
            byte[] bytes = (refuse
                    ? "{\"error\":{\"message\":\"Function tools with reasoning_effort are not supported. Set reasoning_effort to 'none'.\"}}"
                    : "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Hi.\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(refuse ? 400 : 200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        BaobabAiRequest original = request(base, "sk-test");
        BaobabAiRequest withEffort = new BaobabAiRequest(original.connection(), original.model(), "medium", original.maxOutputTokens(),
                original.instructions(), original.turnContext(), original.messages(), original.tools());

        assertThat(provider.send(withEffort, text -> {}).parts()).containsExactly(new BaobabAiMessage.Text("Hi."));
        assertThat(bodies).hasSize(2);
        assertThat(bodies.get(1)).contains("\"reasoning_effort\":\"none\"");

        // Default effort sends nothing; the remembered "none" goes first, so there is no failed round trip.
        bodies.clear();
        assertThat(provider.send(original, text -> {}).parts()).containsExactly(new BaobabAiMessage.Text("Hi."));
        assertThat(bodies).singleElement().asString().contains("\"reasoning_effort\":\"none\"");
    }

    @Test
    void sendsNoEffortWhenEvenNoneIsRefused() throws Exception {
        java.util.List<String> bodies = new java.util.concurrent.CopyOnWriteArrayList<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            String sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            bodies.add(sent);
            boolean refuse = sent.contains("reasoning_effort");
            byte[] bytes = (refuse
                    ? "{\"error\":{\"message\":\"Unrecognized request argument: reasoning_effort\"}}"
                    : "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Hi.\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(refuse ? 400 : 200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        BaobabAiRequest original = request(base, "sk-test");
        BaobabAiRequest withEffort = new BaobabAiRequest(original.connection(), original.model(), "high", original.maxOutputTokens(),
                original.instructions(), original.turnContext(), original.messages(), original.tools());

        assertThat(provider.send(withEffort, text -> {}).parts()).containsExactly(new BaobabAiMessage.Text("Hi."));
        assertThat(bodies).hasSize(3);
        assertThat(bodies.get(2)).doesNotContain("reasoning_effort");
    }

    private BaobabAiRequest request(String base, String key) {
        return new BaobabAiRequest(new BaobabAiConnection(OpenAiCompatibleProvider.ID, key, base), "llama3.1", null, 4000,
                "You are the Baobab assistant.", "Today is Wednesday.",
                List.of(BaobabAiMessage.user("How many customers?"),
                        new BaobabAiMessage(BaobabAiMessage.Role.ASSISTANT, List.of(
                                new BaobabAiMessage.ProviderState("anthropic", "{}"),
                                new BaobabAiMessage.ToolCall("call_0", "list_document_types", Map.of()))),
                        new BaobabAiMessage(BaobabAiMessage.Role.USER, List.of(new BaobabAiMessage.ToolResult("call_0", "[]", false)))),
                List.of(new BaobabAiToolSpec("count_records", "Counts records.", Map.of("type", "object"))));
    }

    private String serve(int status, String body, AtomicReference<String> sent, AtomicReference<String> auth) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            sent.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", status == 200 ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }
}
