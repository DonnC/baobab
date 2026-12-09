package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAiMessage;
import com.baobab.core.ai.BaobabAiMessage.Part;
import com.baobab.core.document.AiMessage;
import com.baobab.core.utils.BaobabJsonUtils;

import java.util.*;

/**
 * How an {@link AiMessage}'s {@code content} is stored: provider-neutral parts plus what Desk shows around them.
 *
 * <pre>{@code
 * { "seq": 3,
 *   "parts": [ {"type":"text","text":"..."}, {"type":"tool_call","id":"c1","name":"read_record","input":{...}},
 *              {"type":"tool_result","call_id":"c1","content":"{...}","error":false} ],
 *   "approvals": [ {"call_id":"c1","tool":"read_record","kind":"READ","summary":"...","changes":{},"status":"pending"} ],
 *   "activity":  [ {"tool":"search_knowledge","summary":"..."} ],
 *   "proposals": [ {"values":{...},"reason":"..."} ] }
 * }</pre>
 */
final class AiTranscript {
    private AiTranscript() {}

    static Map<String, Object> read(AiMessage message) {
        Map<String, Object> content = message.getContent() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(BaobabJsonUtils.toMap(message.getContent()));
        for (String list : List.of("parts", "approvals", "activity", "proposals")) {
            content.putIfAbsent(list, new ArrayList<>());
            content.put(list, new ArrayList<>((List<?>) content.get(list)));
        }
        return content;
    }

    static void write(AiMessage message, Map<String, Object> content) {
        message.setContent(BaobabJsonUtils.toJson(content));
    }

    static int seq(AiMessage message) {
        Object seq = read(message).get("seq");
        return seq instanceof Number number ? number.intValue() : 0;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Map<String, Object> content, String key) {
        return (List<Map<String, Object>>) content.get(key);
    }

    static Map<String, Object> part(Part part) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (part instanceof BaobabAiMessage.Text text) {
            map.put("type", "text");
            map.put("text", text.text());
        } else if (part instanceof BaobabAiMessage.ToolCall call) {
            map.put("type", "tool_call");
            map.put("id", call.id());
            map.put("name", call.name());
            map.put("input", call.input());
        } else if (part instanceof BaobabAiMessage.ToolResult result) {
            map.put("type", "tool_result");
            map.put("call_id", result.callId());
            map.put("content", result.content());
            map.put("error", result.error());
        } else if (part instanceof BaobabAiMessage.ProviderState state) {
            map.put("type", "provider_state");
            map.put("provider", state.provider());
            map.put("json", state.json());
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    static Part part(Map<String, Object> map) {
        return switch (String.valueOf(map.get("type"))) {
            case "tool_call" -> new BaobabAiMessage.ToolCall((String) map.get("id"), (String) map.get("name"),
                    map.get("input") instanceof Map<?, ?> input ? (Map<String, Object>) input : Map.of());
            case "tool_result" -> new BaobabAiMessage.ToolResult((String) map.get("call_id"), String.valueOf(map.get("content")),
                    Boolean.TRUE.equals(map.get("error")));
            case "provider_state" -> new BaobabAiMessage.ProviderState(String.valueOf(map.get("provider")),
                    String.valueOf(map.get("json")));
            default -> new BaobabAiMessage.Text(String.valueOf(map.getOrDefault("text", "")));
        };
    }

    /** The text of a message's parts, joined. */
    static String text(Map<String, Object> content) {
        StringBuilder text = new StringBuilder();
        for (Map<String, Object> part : list(content, "parts")) {
            if ("text".equals(part.get("type"))) text.append(part.get("text"));
        }
        return text.toString();
    }
}
