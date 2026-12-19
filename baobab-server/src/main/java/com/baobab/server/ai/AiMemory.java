package com.baobab.server.ai;

import org.springframework.ai.chat.messages.AbstractMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.part.MessagePart;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.messages.part.TextPart;
import org.springframework.ai.chat.messages.part.ToolCallPart;
import org.springframework.ai.chat.messages.part.ToolResultPart;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What of a conversation the model sees on each request. A conversation is stored whole, but a request carries only:
 * <ol>
 *   <li>the latest {@value #MESSAGES} messages, starting at a question, so every tool call keeps its result;</li>
 *   <li>tool results from before the last {@value #RECENT_QUESTIONS} questions shortened to {@value #OLD_RESULT}
 *   characters, because the answers built on them are still there and the model can run the tool again;</li>
 *   <li>at most {@value #BUDGET} characters (roughly 30,000 tokens), dropping whole older questions first.</li>
 * </ol>
 * The instructions and knowledge primer go first and unchanged, so providers that cache prompts (Anthropic) reuse
 * them across requests; older turns only change when a new question arrives.
 */
final class AiMemory {
    static final int MESSAGES = 60;
    static final int RECENT_QUESTIONS = 2;
    static final int OLD_RESULT = 600;
    static final int BUDGET = 120_000;

    /** One stored message: {@code question} marks the start of a user's turn. */
    record Entry(boolean question, Message message) {}

    private AiMemory() {
    }

    static List<Message> window(List<Entry> history) {
        int start = Math.max(0, history.size() - MESSAGES);
        while (start > 0 && !history.get(start).question()) start--;
        List<Entry> kept = new ArrayList<>(history.subList(start, history.size()));

        int questions = 0;
        int recentFrom = 0;
        for (int i = kept.size() - 1; i >= 0; i--) {
            if (kept.get(i).question() && ++questions == RECENT_QUESTIONS) { recentFrom = i; break; }
        }
        List<Message> messages = new ArrayList<>();
        for (int i = 0; i < kept.size(); i++) {
            Message message = kept.get(i).message();
            messages.add(i < recentFrom ? shortenResults(message) : message);
        }

        int size = messages.stream().mapToInt(AiMemory::size).sum();
        int drop = 0;
        while (size > BUDGET) {
            int next = drop + 1;
            while (next < kept.size() && !kept.get(next).question()) next++;
            if (next >= kept.size()) break; // never drop the latest question
            for (int i = drop; i < next; i++) size -= size(messages.get(i));
            drop = next;
        }
        return messages.subList(drop, messages.size());
    }

    private static Message shortenResults(Message message) {
        if (!(message instanceof ToolResponseMessage results)) return message;
        return ToolResponseMessage.builder().results(results.getResults().stream().map(AiMemory::shorten).toList()).build();
    }

    private static ToolResultPart shorten(ToolResultPart result) {
        String text = result.toToolResponse().responseData();
        return text == null || text.length() <= OLD_RESULT ? result : AiToolbox.result(result.id(), result.name(),
                text.substring(0, OLD_RESULT) + "… [earlier result shortened; run the tool again if you need it]", result.isError());
    }

    static int size(Message message) {
        int size = 0;
        for (MessagePart part : ((AbstractMessage) message).getParts()) {
            size += switch (part) {
                case TextPart text -> text.text().length();
                case ToolResultPart result -> Objects.toString(result.toToolResponse().responseData(), "").length();
                case ToolCallPart call -> Objects.toString(call.toolCall().arguments(), "").length();
                case ReasoningPart thought -> Objects.toString(thought.text(), "").length()
                        + (thought.payload() == null ? 0 : thought.payload().data().length());
                default -> 0;
            };
        }
        return size;
    }
}
