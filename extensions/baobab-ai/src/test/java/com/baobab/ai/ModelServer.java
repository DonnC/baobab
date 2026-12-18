package com.baobab.ai;

import com.baobab.core.utils.BaobabJsonUtils;
import com.sun.net.httpserver.HttpServer;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.messages.part.MessagePart;
import org.springframework.ai.chat.messages.part.TextPart;
import org.springframework.ai.chat.messages.part.ToolCallPart;
import org.springframework.ai.chat.messages.part.ToolResultPart;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** A model API on this machine that gives one fixed answer and keeps what it was sent. */
public final class ModelServer implements AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public final List<JsonNode> bodies = new CopyOnWriteArrayList<>();
    public final List<String> paths = new CopyOnWriteArrayList<>();
    public final List<Map<String, List<String>>> headers = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    public ModelServer(int status, String answer) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            headers.add(Map.copyOf(exchange.getRequestHeaders()));
            bodies.add(JSON.readTree(exchange.getRequestBody().readAllBytes()));
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", status == 200 ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    public String url() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    @Override
    public void close() { server.stop(0); }

    /** Two system messages, a question, a call with {@code before} in front of it, and its result. */
    public static Prompt conversation(ChatModel model, MessagePart... before) {
        List<MessagePart> reply = new ArrayList<>(List.of(before));
        reply.add(new ToolCallPart(new AssistantMessage.ToolCall("call-1", "function", "count_records", "{\"document_type\":\"Customer\"}"), null, Map.of()));
        List<Message> messages = List.of(new SystemMessage("You are the Baobab assistant."), new SystemMessage("Today is 2026-12-09."),
                new UserMessage("How many customers?"), AssistantMessage.builder().parts(reply).build(),
                ToolResponseMessage.builder().results(List.of(new ToolResultPart("call-1", "count_records",
                        List.of(TextPart.of("{\"count\":3}")), false, null, Map.of()))).build());
        return new Prompt(messages, ((ToolCallingChatOptions) model.getOptions()).mutate().toolCallbacks(List.of(new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder().name("count_records").description("Counts records.").inputSchema(
                        "{\"type\":\"object\",\"properties\":{\"document_type\":{\"type\":\"string\"}},\"required\":[\"document_type\"]}").build();
            }

            @Override
            public String call(String input) { throw new AssertionError("the model class must not run tools"); }
        })).build());
    }

    public static void json() { new BaobabJsonUtils(JsonMapper.builderWithJackson2Defaults().build()); }
}
