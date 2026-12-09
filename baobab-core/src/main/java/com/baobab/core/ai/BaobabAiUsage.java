package com.baobab.core.ai;

/** Tokens used by one call. Cached input is reported separately when the provider says so. */
public record BaobabAiUsage(long inputTokens, long outputTokens, long cachedInputTokens) {
    public static final BaobabAiUsage NONE = new BaobabAiUsage(0, 0, 0);

    public BaobabAiUsage plus(BaobabAiUsage other) {
        return new BaobabAiUsage(inputTokens + other.inputTokens, outputTokens + other.outputTokens,
                cachedInputTokens + other.cachedInputTokens);
    }
}
