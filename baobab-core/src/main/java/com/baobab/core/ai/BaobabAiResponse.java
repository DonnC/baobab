package com.baobab.core.ai;

import java.util.List;

/** A model's complete reply: its parts in order, why it stopped and what it cost. */
public record BaobabAiResponse(List<BaobabAiMessage.Part> parts, StopReason stopReason, BaobabAiUsage usage) {

    public enum StopReason {
        /** The answer is complete. */
        END,
        /** The model wants tool results before it continues. */
        TOOL_USE,
        /** The reply hit the output limit. */
        MAX_TOKENS,
        /** The model declined. */
        REFUSAL,
        OTHER
    }

    public List<BaobabAiMessage.ToolCall> toolCalls() {
        return parts.stream().filter(BaobabAiMessage.ToolCall.class::isInstance).map(BaobabAiMessage.ToolCall.class::cast).toList();
    }
}
