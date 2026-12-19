package com.baobab.core.ai;

import org.jspecify.annotations.Nullable;

/**
 * How AI Settings asks the model to answer.
 *
 * @param effort {@code low}, {@code medium} or {@code high}, or null to leave it to the model
 */
public record BaobabAiModelOptions(String model, @Nullable String effort, int maxOutputTokens) {
}
