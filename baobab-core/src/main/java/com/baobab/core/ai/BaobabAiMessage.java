package com.baobab.core.ai;

import java.util.List;
import java.util.Map;

/**
 * A provider-neutral message. A {@link Role#USER} message holds the person's text or the results of tool calls; an
 * {@link Role#ASSISTANT} message holds the model's text and the tool calls it made.
 */
public record BaobabAiMessage(Role role, List<Part> parts) {

    public enum Role { USER, ASSISTANT }

    /** One piece of a message. */
    public sealed interface Part permits Text, ToolCall, ToolResult, ProviderState {}

    /** Plain text. */
    public record Text(String text) implements Part {}

    /** The model asks to run tool {@code name} with {@code input}; {@code id} pairs it with its result. */
    public record ToolCall(String id, String name, Map<String, Object> input) implements Part {}

    /** The outcome of the tool call {@code callId}: JSON or text, and whether it failed. */
    public record ToolResult(String callId, String content, boolean error) implements Part {}

    /**
     * Provider data that must be sent back unchanged in later requests, such as Anthropic thinking blocks with their
     * signatures. {@code provider} is the provider id that produced it; other providers ignore it. {@code json} is
     * the provider's own encoding. It is never shown to the person.
     */
    public record ProviderState(String provider, String json) implements Part {}

    public static BaobabAiMessage user(String text) { return new BaobabAiMessage(Role.USER, List.of(new Text(text))); }
}
