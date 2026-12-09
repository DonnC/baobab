package com.baobab.core.ai;

import java.util.Map;

/** What the model sees of a tool: its name, when to use it, and a JSON Schema for its input. */
public record BaobabAiToolSpec(String name, String description, Map<String, Object> inputSchema) {
}
