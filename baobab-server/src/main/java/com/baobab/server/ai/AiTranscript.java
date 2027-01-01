package com.baobab.server.ai;

import com.baobab.core.document.AiMessage;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.ai.chat.messages.part.MessagePart;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How an {@link AiMessage}'s {@code content} is stored: Spring AI's message parts plus what Desk shows around them.
 *
 * <pre>{@code
 * { "seq": 3,
 *   "parts": [ {"type":"text","text":"..."}, {"type":"tool_call","toolCall":{...}}, {"type":"tool_result",...} ],
 *   "approvals": [ {"call_id":"c1","tool":"read_record","kind":"READ","summary":"...","changes":{},"status":"pending"} ],
 *   "activity":  [ {"tool":"search_knowledge","summary":"..."} ],
 *   "proposals": [ {"values":{...},"reason":"..."} ] }
 * }</pre>
 */
final class AiTranscript {
    static final String PARTS = "parts";
    static final String APPROVALS = "approvals";
    static final String ACTIVITY = "activity";
    static final String PROPOSALS = "proposals";
    /** For a reply that waits on the user: how each call it did not ask about stood then (not_needed, allowed_for_chat or refused). */
    static final String PREPARED = "prepared";

    private AiTranscript() {}

    /** Content with every list in place. */
    static Map<String, Object> empty() {
        Map<String, Object> content = new LinkedHashMap<>();
        for (String list : List.of(PARTS, APPROVALS, ACTIVITY, PROPOSALS)) content.put(list, new ArrayList<>());
        return content;
    }

    static Map<String, Object> of(List<? extends MessagePart> parts) {
        Map<String, Object> content = empty();
        parts.forEach(part -> list(content, PARTS).add(part(part)));
        return content;
    }

    static Map<String, Object> read(AiMessage message) {
        Map<String, Object> content = empty();
        if (message.getContent() != null) {
            BaobabJsonUtils.toMap(message.getContent()).forEach((key, value) ->
                    content.put(key, value instanceof List<?> list ? new ArrayList<>(list) : value));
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

    static Map<String, Object> part(MessagePart part) {
        return BaobabJsonUtils.toMap(BaobabJsonUtils.toJson(part));
    }

    static List<MessagePart> parts(Map<String, Object> content) {
        return list(content, PARTS).stream().map(part -> BaobabJsonUtils.fromJson(BaobabJsonUtils.toJson(part), MessagePart.class)).toList();
    }

    /** The text of a message's parts, joined. */
    static String text(Map<String, Object> content) {
        StringBuilder text = new StringBuilder();
        for (Map<String, Object> part : list(content, PARTS)) {
            if ("text".equals(part.get("type"))) text.append(part.get("text"));
        }
        return text.toString();
    }
}
