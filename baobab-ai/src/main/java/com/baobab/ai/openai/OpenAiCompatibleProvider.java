package com.baobab.ai.openai;

import com.baobab.core.ai.BaobabAiConnection;
import com.baobab.core.ai.BaobabAiMessage;
import com.baobab.core.ai.BaobabAiModel;
import com.baobab.core.ai.BaobabAiProvider;
import com.baobab.core.ai.BaobabAiRequest;
import com.baobab.core.ai.BaobabAiResponse;
import com.baobab.core.ai.BaobabAiToolSpec;
import com.baobab.core.ai.BaobabAiUsage;
import com.baobab.core.exception.BaobabAiException;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Any server that speaks the OpenAI Chat Completions API: OpenAI itself, Google Gemini's OpenAI endpoint
 * ({@code https://generativelanguage.googleapis.com/v1beta/openai}), Ollama ({@code http://localhost:11434/v1}) and
 * other compatible gateways. Set the base URL in AI Settings; it defaults to OpenAI.
 *
 * <p>It uses the JDK HTTP client rather than an SDK, so each server's small differences can be handled here:</p>
 * <ul>
 *   <li>The key is optional, because local servers such as Ollama need none.</li>
 *   <li>OpenAI itself takes {@code max_completion_tokens}; other servers take {@code max_tokens}.</li>
 *   <li>Effort becomes {@code reasoning_effort}, which only reasoning models accept, so choose Default for others.</li>
 *   <li>Some servers report {@code stop} while asking for tools, and some leave out call ids; both are handled.</li>
 * </ul>
 */
@Component
public class OpenAiCompatibleProvider implements BaobabAiProvider {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OpenAiCompatibleProvider.class);
    private static final String NO_EFFORT = "";
    /** The reasoning_effort that worked for a server and model after the asked one was refused ("" for none sent). */
    private final Map<String, String> efforts = new java.util.concurrent.ConcurrentHashMap<>();

    public static final String ID = "openai-compatible";
    static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String label() {
        return "OpenAI-compatible (OpenAI, Gemini, Ollama)";
    }

    @Override
    public boolean requiresApiKey() {
        return false;
    }

    @Override
    public List<BaobabAiModel> models(BaobabAiConnection connection) {
        HttpRequest request = builder(connection, "/models").GET().timeout(Duration.ofSeconds(30)).build();
        HttpResponse<String> response = call(() -> http.send(request, HttpResponse.BodyHandlers.ofString()));
        if (response.statusCode() >= 300) throw failure(response.statusCode(), response.body());
        Object data = Objects.requireNonNullElse(BaobabJsonUtils.toMap(response.body()), Map.of()).get("data");
        List<BaobabAiModel> models = new ArrayList<>();
        if (data instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> model && model.get("id") != null) {
                    String id = String.valueOf(model.get("id"));
                    models.add(new BaobabAiModel(id, id));
                }
            }
        }
        return models;
    }

    @Override
    public BaobabAiResponse send(BaobabAiRequest request, Consumer<String> onText) {
        Map<String, Object> body = body(request);
        String key = request.connection().baseUrl() + " " + request.model();
        String remembered = efforts.get(key);
        if (remembered != null) effort(body, remembered);
        // Some models refuse reasoning_effort with tools on this endpoint, and some reason by default and then refuse
        // tools unless it is "none". Try what was asked, then "none", then nothing, and remember what worked.
        List<String> tries = new ArrayList<>();
        tries.add(effortOf(body));
        if (!"none".equals(effortOf(body))) tries.add("none");
        if (effortOf(body) != null) tries.add(null);
        RejectedEffort last = null;
        for (String effort : tries) {
            effort(body, effort);
            try {
                BaobabAiResponse response = post(request.connection(), body, onText);
                if (last != null) {
                    efforts.put(key, effort == null ? NO_EFFORT : effort);
                    log.warn("Model {} refused the requested reasoning_effort; using {}. Set Effort to Default in AI Settings.",
                            request.model(), effort == null ? "none sent" : effort);
                }
                return response;
            } catch (RejectedEffort rejected) {
                last = rejected;
            }
        }
        throw failure(400, last.body);
    }

    private static String effortOf(Map<String, Object> body) {
        Object effort = body.get("reasoning_effort");
        return effort == null ? null : effort.toString();
    }

    private static void effort(Map<String, Object> body, String effort) {
        if (effort == null || NO_EFFORT.equals(effort)) body.remove("reasoning_effort");
        else body.put("reasoning_effort", effort);
    }

    private BaobabAiResponse post(BaobabAiConnection connection, Map<String, Object> body, Consumer<String> onText) {
        HttpRequest http = builder(connection, "/chat/completions")
                .header("Content-Type", "application/json")
                .timeout(Duration.ofMinutes(10))
                .POST(HttpRequest.BodyPublishers.ofString(BaobabJsonUtils.toJson(body)))
                .build();
        HttpResponse<Stream<String>> response = call(() -> this.http.send(http, HttpResponse.BodyHandlers.ofLines()));
        try (Stream<String> lines = response.body()) {
            if (response.statusCode() >= 300) {
                String text = String.join("\n", lines.toList());
                if (response.statusCode() == 400 && text.contains("reasoning_effort")) {
                    throw new RejectedEffort(text);
                }
                throw failure(response.statusCode(), text);
            }
            return read(lines.iterator(), onText);
        }
    }

    /** The server refused {@code reasoning_effort} for this model. */
    private static final class RejectedEffort extends RuntimeException {
        final String body;
        RejectedEffort(String body) { super(null, null, false, false); this.body = body; }
    }

    Map<String, Object> body(BaobabAiRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", request.model());
        body.put("messages", messages(request));
        if (!request.tools().isEmpty()) {
            body.put("tools", request.tools().stream().map(OpenAiCompatibleProvider::tool).toList());
        }
        body.put(isOpenAi(request.connection()) ? "max_completion_tokens" : "max_tokens", request.maxOutputTokens());
        if (request.effort() != null && !request.effort().isBlank()) body.put("reasoning_effort", request.effort().trim());
        body.put("stream", true);
        body.put("stream_options", Map.of("include_usage", true));
        return body;
    }

    private static List<Map<String, Object>> messages(BaobabAiRequest request) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", request.instructions()));
        if (request.turnContext() != null && !request.turnContext().isBlank()) {
            messages.add(Map.of("role", "system", "content", request.turnContext()));
        }
        for (BaobabAiMessage message : request.messages()) {
            StringBuilder text = new StringBuilder();
            List<Map<String, Object>> calls = new ArrayList<>();
            for (BaobabAiMessage.Part part : message.parts()) {
                if (part instanceof BaobabAiMessage.Text value) {
                    text.append(value.text());
                } else if (part instanceof BaobabAiMessage.ToolCall call) {
                    calls.add(Map.of("id", call.id(), "type", "function", "function", Map.of(
                            "name", call.name(), "arguments", BaobabJsonUtils.toJson(call.input() == null ? Map.of() : call.input()))));
                } else if (part instanceof BaobabAiMessage.ToolResult result) {
                    messages.add(Map.of("role", "tool", "tool_call_id", result.callId(),
                            "content", (result.error() ? "Error: " : "") + Objects.toString(result.content(), "")));
                }
            }
            if (message.role() == BaobabAiMessage.Role.ASSISTANT) {
                if (text.isEmpty() && calls.isEmpty()) continue;
                Map<String, Object> assistant = new LinkedHashMap<>();
                assistant.put("role", "assistant");
                assistant.put("content", text.isEmpty() ? null : text.toString());
                if (!calls.isEmpty()) assistant.put("tool_calls", calls);
                messages.add(assistant);
            } else if (!text.isEmpty()) {
                messages.add(Map.of("role", "user", "content", text.toString()));
            }
        }
        return messages;
    }

    private static Map<String, Object> tool(BaobabAiToolSpec spec) {
        return Map.of("type", "function", "function", Map.of(
                "name", spec.name(),
                "description", spec.description(),
                "parameters", spec.inputSchema() == null ? Map.of("type", "object") : spec.inputSchema()));
    }

    /** Reads the server-sent events of a streamed completion into one reply. */
    @SuppressWarnings("unchecked")
    static BaobabAiResponse read(Iterator<String> lines, Consumer<String> onText) {
        StringBuilder text = new StringBuilder();
        Map<Integer, String[]> calls = new TreeMap<>();
        String finish = null;
        BaobabAiUsage usage = BaobabAiUsage.NONE;
        while (lines.hasNext()) {
            String line = lines.next().trim();
            if (!line.startsWith("data:")) continue;
            String data = line.substring(5).trim();
            if (data.equals("[DONE]")) break;
            Map<String, Object> chunk = BaobabJsonUtils.toMap(data);
            if (chunk == null) continue;
            if (chunk.get("error") instanceof Map<?, ?> error) {
                throw new BaobabAiException(BaobabAiException.Reason.PROVIDER_FAILED,
                        "The model server returned an error: " + error.get("message"));
            }
            if (chunk.get("usage") instanceof Map<?, ?> reported) usage = usage((Map<String, Object>) reported);
            if (!(chunk.get("choices") instanceof List<?> choices) || choices.isEmpty()) continue;
            Map<String, Object> choice = (Map<String, Object>) choices.get(0);
            if (choice.get("finish_reason") instanceof String reason) finish = reason;
            if (!(choice.get("delta") instanceof Map<?, ?> delta)) continue;
            if (delta.get("content") instanceof String piece && !piece.isEmpty()) {
                text.append(piece);
                onText.accept(piece);
            }
            if (delta.get("tool_calls") instanceof List<?> deltas) {
                for (Object item : deltas) {
                    Map<String, Object> call = (Map<String, Object>) item;
                    int index = call.get("index") instanceof Number number ? number.intValue() : calls.size();
                    String[] slot = calls.computeIfAbsent(index, ignored -> new String[]{null, "", ""});
                    if (call.get("id") instanceof String id && !id.isBlank()) slot[0] = id;
                    if (call.get("function") instanceof Map<?, ?> function) {
                        if (function.get("name") instanceof String name) slot[1] += name;
                        if (function.get("arguments") instanceof String arguments) slot[2] += arguments;
                    }
                }
            }
        }
        List<BaobabAiMessage.Part> parts = new ArrayList<>();
        if (!text.isEmpty()) parts.add(new BaobabAiMessage.Text(text.toString()));
        for (String[] call : calls.values()) {
            Map<String, Object> input = call[2].isBlank() ? Map.of() : safeMap(call[2]);
            parts.add(new BaobabAiMessage.ToolCall(call[0] != null ? call[0] : "call_" + UUID.randomUUID(), call[1],
                    input == null ? Map.of() : input));
        }
        return new BaobabAiResponse(parts, stopReason(finish, !calls.isEmpty()), usage);
    }

    private static BaobabAiResponse.StopReason stopReason(String finish, boolean calledTools) {
        if ("length".equals(finish)) return BaobabAiResponse.StopReason.MAX_TOKENS;
        if ("content_filter".equals(finish)) return BaobabAiResponse.StopReason.REFUSAL;
        if (calledTools) return BaobabAiResponse.StopReason.TOOL_USE;
        if (finish == null || "stop".equals(finish)) return BaobabAiResponse.StopReason.END;
        return BaobabAiResponse.StopReason.OTHER;
    }

    @SuppressWarnings("unchecked")
    private static BaobabAiUsage usage(Map<String, Object> usage) {
        long cached = usage.get("prompt_tokens_details") instanceof Map<?, ?> details
                ? number(((Map<String, Object>) details).get("cached_tokens")) : 0;
        return new BaobabAiUsage(number(usage.get("prompt_tokens")), number(usage.get("completion_tokens")), cached);
    }

    private static long number(Object value) {
        return value instanceof Number number ? number.longValue() : 0;
    }

    private static boolean isOpenAi(BaobabAiConnection connection) {
        return baseUrl(connection).startsWith(DEFAULT_BASE_URL);
    }

    private static String baseUrl(BaobabAiConnection connection) {
        String base = connection == null || connection.baseUrl() == null || connection.baseUrl().isBlank()
                ? DEFAULT_BASE_URL : connection.baseUrl().trim();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private static HttpRequest.Builder builder(BaobabAiConnection connection, String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl(connection) + path));
        if (connection != null && connection.apiKey() != null && !connection.apiKey().isBlank()) {
            builder.header("Authorization", "Bearer " + connection.apiKey());
        }
        return builder;
    }

    private interface Call<T> {
        T run() throws IOException, InterruptedException;
    }

    private static <T> T call(Call<T> call) {
        try {
            return call.run();
        } catch (IOException failure) {
            throw new BaobabAiException(BaobabAiException.Reason.PROVIDER_FAILED,
                    "The model server could not be reached: " + failure.getMessage(), failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabAiException(BaobabAiException.Reason.PROVIDER_FAILED, "The request was interrupted.", interrupted);
        }
    }

    private static BaobabAiException failure(int status, String body) {
        String detail = "HTTP " + status;
        Map<String, Object> parsed = body == null || body.isBlank() ? null : safeMap(body);
        if (parsed != null && parsed.get("error") instanceof Map<?, ?> error && error.get("message") != null) {
            detail = String.valueOf(error.get("message"));
        }
        if (status == 401 || status == 403) {
            return new BaobabAiException(BaobabAiException.Reason.PROVIDER_AUTHENTICATION, "The model server rejected the API key: " + detail);
        }
        if (status == 429 || status == 503) {
            return new BaobabAiException(BaobabAiException.Reason.PROVIDER_RATE_LIMITED,
                    "The model server is busy or the rate limit was reached. Try again shortly.");
        }
        return new BaobabAiException(BaobabAiException.Reason.PROVIDER_FAILED, "The model server returned an error: " + detail);
    }

    private static Map<String, Object> safeMap(String body) {
        try {
            return BaobabJsonUtils.toMap(body);
        } catch (RuntimeException notJson) {
            return null;
        }
    }
}
