package com.baobab.ai.anthropic;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.RedactedThinkingBlockParam;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ThinkingBlockParam;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlockParam;
import com.anthropic.models.messages.Usage;
import com.anthropic.models.models.ModelInfo;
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
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Claude models through the official Anthropic Java SDK.
 *
 * <ul>
 *   <li>Replies stream; text reaches {@code onText} as it is generated.</li>
 *   <li>The instructions and the tool list are identical for every question in a workspace, so they are marked for
 *       prompt caching. The per-question context follows as a second, uncached system block, and the conversation
 *       itself uses automatic caching so a tool loop re-reads its earlier turns from the cache.</li>
 *   <li>Thinking is left to the model's default (always on for Claude Opus 5.5). Effort maps to
 *       {@code output_config.effort}; choose Default in AI Settings for models without effort control.</li>
 *   <li>Thinking blocks come back as {@link BaobabAiMessage.ProviderState} parts and are sent back unchanged, which
 *       the API requires while a tool loop is running.</li>
 *   <li>Tool input streams eagerly, so a reply cut off at the length limit can hold incomplete input. The assistant
 *       never runs calls from such a reply.</li>
 * </ul>
 */
@Component
public class AnthropicAiProvider implements BaobabAiProvider {

    public static final String ID = "anthropic";
    private static final int MAX_CLIENTS = 8;
    private static final int MAX_MODELS = 200;

    private final Map<String, AnthropicClient> clients = new ConcurrentHashMap<>();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String label() {
        return "Anthropic (Claude)";
    }

    @Override
    public List<BaobabAiModel> models(BaobabAiConnection connection) {
        try {
            List<BaobabAiModel> models = new ArrayList<>();
            for (ModelInfo model : client(connection).models().list().autoPager()) {
                models.add(new BaobabAiModel(model.id(), model.displayName()));
                if (models.size() >= MAX_MODELS) break;
            }
            return models;
        } catch (AnthropicException failure) {
            throw translate(failure);
        }
    }

    @Override
    public BaobabAiResponse send(BaobabAiRequest request, Consumer<String> onText) {
        MessageCreateParams params = params(request);
        MessageAccumulator accumulator = MessageAccumulator.create();
        try (StreamResponse<RawMessageStreamEvent> stream = client(request.connection()).messages().createStreaming(params)) {
            stream.stream().forEach(event -> {
                accumulator.accumulate(event);
                event.contentBlockDelta()
                        .flatMap(delta -> delta.delta().text())
                        .ifPresent(text -> onText.accept(text.text()));
            });
        } catch (AnthropicException failure) {
            throw translate(failure);
        }
        return response(accumulator.message());
    }

    MessageCreateParams params(BaobabAiRequest request) {
        List<TextBlockParam> system = new ArrayList<>();
        system.add(TextBlockParam.builder()
                .text(request.instructions())
                .cacheControl(CacheControlEphemeral.builder().build())
                .build());
        if (request.turnContext() != null && !request.turnContext().isBlank()) {
            system.add(TextBlockParam.builder().text(request.turnContext()).build());
        }
        MessageCreateParams.Builder builder = MessageCreateParams.builder()
                .model(request.model())
                .maxTokens(request.maxOutputTokens())
                .systemOfTextBlockParams(system)
                .cacheControl(CacheControlEphemeral.builder().build());
        effort(request.effort()).ifPresent(effort -> builder.outputConfig(OutputConfig.builder().effort(effort).build()));
        for (BaobabAiToolSpec spec : request.tools()) {
            builder.addTool(tool(spec));
        }
        for (BaobabAiMessage message : request.messages()) {
            List<ContentBlockParam> blocks = blocks(message);
            if (blocks.isEmpty()) continue;
            builder.addMessage(message.role() == BaobabAiMessage.Role.USER
                    ? MessageParam.ofUserOfContentBlockParams(blocks)
                    : MessageParam.ofAssistantOfContentBlockParams(blocks));
        }
        return builder.build();
    }

    private static Optional<OutputConfig.Effort> effort(String effort) {
        if (effort == null || effort.isBlank()) return Optional.empty();
        return Optional.of(switch (effort.trim().toLowerCase()) {
            case "low" -> OutputConfig.Effort.LOW;
            case "high" -> OutputConfig.Effort.HIGH;
            default -> OutputConfig.Effort.MEDIUM;
        });
    }

    @SuppressWarnings("unchecked")
    private static Tool tool(BaobabAiToolSpec spec) {
        Map<String, Object> schema = spec.inputSchema() == null ? Map.of() : spec.inputSchema();
        Tool.InputSchema.Builder input = Tool.InputSchema.builder()
                .properties(JsonValue.from(schema.getOrDefault("properties", Map.of())));
        if (schema.get("required") instanceof List<?> required && !required.isEmpty()) {
            input.required((List<String>) required);
        }
        schema.forEach((key, value) -> {
            if (!List.of("type", "properties", "required").contains(key)) input.putAdditionalProperty(key, JsonValue.from(value));
        });
        return Tool.builder()
                .name(spec.name())
                .description(spec.description())
                .inputSchema(input.build())
                .eagerInputStreaming(true)
                .build();
    }

    private static List<ContentBlockParam> blocks(BaobabAiMessage message) {
        List<ContentBlockParam> blocks = new ArrayList<>();
        for (BaobabAiMessage.Part part : message.parts()) {
            if (part instanceof BaobabAiMessage.Text text) {
                if (!text.text().isEmpty()) blocks.add(ContentBlockParam.ofText(TextBlockParam.builder().text(text.text()).build()));
            } else if (part instanceof BaobabAiMessage.ToolCall call) {
                ToolUseBlockParam.Input.Builder input = ToolUseBlockParam.Input.builder();
                (call.input() == null ? Map.<String, Object>of() : call.input())
                        .forEach((key, value) -> input.putAdditionalProperty(key, JsonValue.from(value)));
                blocks.add(ContentBlockParam.ofToolUse(ToolUseBlockParam.builder()
                        .id(call.id()).name(call.name()).input(input.build()).build()));
            } else if (part instanceof BaobabAiMessage.ToolResult result) {
                blocks.add(ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                        .toolUseId(result.callId())
                        .content(result.content() == null || result.content().isEmpty() ? "(empty)" : result.content())
                        .isError(result.error())
                        .build()));
            } else if (part instanceof BaobabAiMessage.ProviderState state && ID.equals(state.provider())) {
                thinking(state.json()).ifPresent(blocks::add);
            }
        }
        return blocks;
    }

    private static Optional<ContentBlockParam> thinking(String json) {
        Map<String, Object> block = BaobabJsonUtils.toMap(json);
        if (block == null) return Optional.empty();
        if ("redacted_thinking".equals(block.get("type"))) {
            return Optional.of(ContentBlockParam.ofRedactedThinking(RedactedThinkingBlockParam.builder()
                    .data(String.valueOf(block.get("data"))).build()));
        }
        if ("thinking".equals(block.get("type"))) {
            return Optional.of(ContentBlockParam.ofThinking(ThinkingBlockParam.builder()
                    .thinking(String.valueOf(block.getOrDefault("thinking", "")))
                    .signature(String.valueOf(block.get("signature")))
                    .build()));
        }
        return Optional.empty();
    }

    @SuppressWarnings("unchecked")
    static BaobabAiResponse response(Message message) {
        List<BaobabAiMessage.Part> parts = new ArrayList<>();
        for (ContentBlock block : message.content()) {
            block.thinking().ifPresent(thinking -> parts.add(state(Map.of(
                    "type", "thinking", "thinking", thinking.thinking(), "signature", thinking.signature()))));
            block.redactedThinking().ifPresent(redacted -> parts.add(state(Map.of(
                    "type", "redacted_thinking", "data", redacted.data()))));
            block.text().ifPresent(text -> parts.add(new BaobabAiMessage.Text(text.text())));
            block.toolUse().ifPresent(use -> {
                Map<String, Object> input;
                try {
                    Object converted = use._input().convert(Map.class);
                    input = converted instanceof Map<?, ?> map ? new LinkedHashMap<>((Map<String, Object>) map) : Map.of();
                } catch (RuntimeException invalid) {
                    input = Map.of();
                }
                parts.add(new BaobabAiMessage.ToolCall(use.id(), use.name(), input));
            });
        }
        return new BaobabAiResponse(parts, stopReason(message.stopReason().orElse(null)), usage(message.usage()));
    }

    private static BaobabAiMessage.ProviderState state(Map<String, Object> block) {
        return new BaobabAiMessage.ProviderState(ID, BaobabJsonUtils.toJson(block));
    }

    private static BaobabAiResponse.StopReason stopReason(StopReason reason) {
        if (reason == null) return BaobabAiResponse.StopReason.OTHER;
        if (reason.equals(StopReason.END_TURN) || reason.equals(StopReason.STOP_SEQUENCE)) return BaobabAiResponse.StopReason.END;
        if (reason.equals(StopReason.TOOL_USE)) return BaobabAiResponse.StopReason.TOOL_USE;
        if (reason.equals(StopReason.MAX_TOKENS) || reason.equals(StopReason.MODEL_CONTEXT_WINDOW_EXCEEDED)) {
            return BaobabAiResponse.StopReason.MAX_TOKENS;
        }
        if (reason.equals(StopReason.REFUSAL)) return BaobabAiResponse.StopReason.REFUSAL;
        return BaobabAiResponse.StopReason.OTHER;
    }

    private static BaobabAiUsage usage(Usage usage) {
        long written = usage.cacheCreationInputTokens().orElse(0L);
        long read = usage.cacheReadInputTokens().orElse(0L);
        return new BaobabAiUsage(usage.inputTokens() + written + read, usage.outputTokens(), read);
    }

    static BaobabAiException translate(AnthropicException failure) {
        if (failure instanceof AnthropicServiceException service) {
            int status = service.statusCode();
            String detail = service.apiMessage().orElse("HTTP " + status);
            if (status == 401 || status == 403) {
                return new BaobabAiException(BaobabAiException.Reason.PROVIDER_AUTHENTICATION,
                        "Anthropic rejected the API key: " + detail, failure);
            }
            if (status == 429 || status == 529) {
                return new BaobabAiException(BaobabAiException.Reason.PROVIDER_RATE_LIMITED,
                        "Anthropic is busy or the rate limit was reached. Try again shortly.", failure);
            }
            return new BaobabAiException(BaobabAiException.Reason.PROVIDER_FAILED, "Anthropic returned an error: " + detail, failure);
        }
        return new BaobabAiException(BaobabAiException.Reason.PROVIDER_FAILED,
                "Anthropic could not be reached: " + failure.getMessage(), failure);
    }

    /** One client per key and endpoint, so connections are reused. Clients hold no conversation state. */
    private AnthropicClient client(BaobabAiConnection connection) {
        if (connection == null || connection.apiKey() == null || connection.apiKey().isBlank()) {
            throw new BaobabAiException(BaobabAiException.Reason.NOT_CONFIGURED, "No Anthropic API key is set in AI Settings.");
        }
        String key = fingerprint(connection.apiKey() + "\n" + Optional.ofNullable(connection.baseUrl()).orElse(""));
        AnthropicClient existing = clients.get(key);
        if (existing != null) return existing;
        // Dropped clients may still be streaming another request, so they are not closed; idle connections expire.
        if (clients.size() >= MAX_CLIENTS) clients.clear();
        return clients.computeIfAbsent(key, ignored -> {
            AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder().apiKey(connection.apiKey()).maxRetries(2);
            if (connection.baseUrl() != null && !connection.baseUrl().isBlank()) builder.baseUrl(connection.baseUrl());
            return builder.build();
        });
    }

    private static String fingerprint(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @PreDestroy
    void close() {
        List<AnthropicClient> open = new ArrayList<>(clients.values());
        clients.clear();
        open.forEach(client -> {
            try {
                client.close();
            } catch (RuntimeException ignored) {
                // Closing releases connection pools; a failure here changes nothing for callers.
            }
        });
    }
}
