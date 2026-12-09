package com.baobab.core.ai;

/** A model a provider offers: {@code id} goes into AI Settings, {@code label} is shown in Desk. */
public record BaobabAiModel(String id, String label) {
}
