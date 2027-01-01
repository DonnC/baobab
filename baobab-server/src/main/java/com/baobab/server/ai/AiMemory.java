package com.baobab.server.ai;

import org.springframework.ai.chat.messages.AbstractMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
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
 *   <li>at most {@value #BUDGET} characters (roughly 30,000 tokens), dropping whole older questions first; a latest
 *   question longer than that on its own is shortened.</li>
 * </ol>
 * Each step of an answer is then kept to {@value #REQUEST_BUDGET} characters with its instructions and the tool results
 * gathered so far ({@link #fit}): the oldest results are shortened first.
 * The instructions and knowledge primer go first and unchanged, so providers that cache prompts (Anthropic) reuse
 * them across requests; older turns only change when a new question arrives.
 */
final class AiMemory {
    static final int MESSAGES = 60;
    static final int RECENT_QUESTIONS = 2;
    static final int OLD_RESULT = 600;
    static final int BUDGET = 120_000;
    /** One request to the model: instructions, knowledge, record context, history and this answer's tool results. */
    static final int REQUEST_BUDGET = 200_000;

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
        List<Message> sent = new ArrayList<>(messages.subList(drop, messages.size()));
        int left = sent.stream().mapToInt(AiMemory::size).sum();
        if (left > BUDGET) {
            // The latest question alone is too long: its end is left out, with a note of how much.
            for (int i = sent.size() - 1; i >= 0; i--) {
                if (sent.get(i) instanceof UserMessage question) {
                    sent.set(i, shortenQuestion(question, Math.max(1_000, BUDGET - (left - size(question)))));
                    break;
                }
            }
        }
        return sent;
    }

    private static Message shortenQuestion(UserMessage question, int keep) {
        String text = Objects.toString(question.getText(), "");
        if (text.length() <= keep) return question;
        return new UserMessage(text.substring(0, keep) + "\n… [" + (text.length() - keep)
                + " more characters of this message were left out because it is too long to send]");
    }

    /**
     * The messages of one step, within {@link #REQUEST_BUDGET}: tool results are shortened oldest first until it fits.
     * Returns the same list when it already fits.
     */
    static List<Message> fit(List<Message> messages) {
        int size = messages.stream().mapToInt(AiMemory::size).sum();
        if (size <= REQUEST_BUDGET) return messages;
        List<Message> fitted = new ArrayList<>(messages);
        for (int i = 0; i < fitted.size() && size > REQUEST_BUDGET; i++) {
            if (!(fitted.get(i) instanceof ToolResponseMessage)) continue;
            Message shorter = shortenResults(fitted.get(i));
            size += size(shorter) - size(fitted.get(i));
            fitted.set(i, shorter);
        }
        return fitted;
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

    /** Output a step is assumed to need when it is reserved; the real use replaces it when the model answers. */
    static final int OUTPUT_RESERVE = 2_000;

    /** About how many tokens a step with these messages uses: four characters a token, plus its answer. */
    static long estimateTokens(List<Message> messages) {
        return messages.stream().mapToLong(AiMemory::size).sum() / 4 + OUTPUT_RESERVE;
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
