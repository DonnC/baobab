package com.baobab.server.ai;

import com.baobab.core.document.AiConversation;
import com.baobab.core.document.AiMessage;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** The signed-in user's conversations and their messages, as stored. */
@Component
class AiChats {
    private final AiConversationService conversations;
    private final AiMessageService messages;

    AiChats(AiConversationService conversations, AiMessageService messages) {
        this.conversations = conversations;
        this.messages = messages;
    }

    /** The user's own conversations, newest first; archived ones are left out. */
    List<AiConversation> list(String documentType, String recordName) {
        List<FilterCriterion> filters = new ArrayList<>(visible());
        if (documentType != null) filters.add(new FilterCriterion("document_type", SqlFilterOperator.EQ, documentType));
        if (recordName != null) filters.add(new FilterCriterion("record_name", SqlFilterOperator.EQ, recordName));
        return conversations.getList(BaobabConstants.Resources.AI_CONVERSATION, filters,
                ListOrder.descending("modified_at"), 50, 0);
    }

    /** One of the user's own conversations that is not archived. */
    AiConversation conversation(String id) {
        List<FilterCriterion> filters = new ArrayList<>(visible());
        filters.add(new FilterCriterion("name", SqlFilterOperator.EQ, id));
        // The list query checks ownership; the full record is read after it, since list rows may leave out
        // fields stored as JSON (agent, allowed reads), and saving such a row would drop them.
        conversations.getList(BaobabConstants.Resources.AI_CONVERSATION, filters, 1, 0).stream().findFirst()
                .orElseThrow(() -> new BaobabNotFoundException(BaobabConstants.Resources.AI_CONVERSATION, id));
        return conversations.getDocument(BaobabConstants.Resources.AI_CONVERSATION, id)
                .orElseThrow(() -> new BaobabNotFoundException(BaobabConstants.Resources.AI_CONVERSATION, id));
    }

    /** Messages read for one turn: the newest, enough for the model's memory, the waiting call and the last seq. */
    static final int RECENT = 200;

    /** The conversation's newest {@link #RECENT} messages, oldest first, starting at a question so calls keep their results. */
    List<AiMessage> messages(AiConversation conversation) {
        return page(conversation, null, RECENT).messages();
    }

    /** One page of a conversation, newest last; {@code before} (a created_at) continues to earlier messages. */
    record Page(List<AiMessage> messages, boolean earlier) {
    }

    Page page(AiConversation conversation, @Nullable Instant before, int size) {
        List<FilterCriterion> filters = new ArrayList<>(own());
        filters.add(new FilterCriterion("conversation", SqlFilterOperator.EQ, conversation.getName()));
        if (before != null) filters.add(new FilterCriterion("created_at", SqlFilterOperator.LT, before));
        List<AiMessage> found = new ArrayList<>(messages.getList(BaobabConstants.Resources.AI_MESSAGE, filters,
                com.baobab.core.persistence.ListOrder.descending("created_at"), size + 1, 0));
        boolean earlier = found.size() > size;
        if (earlier) found = new ArrayList<>(found.subList(0, size));
        found.sort(Comparator.comparingInt(AiTranscript::seq));
        // A window cut mid-turn would start with tool results whose calls it left out; start at the first question.
        if (earlier) {
            int first = 0;
            while (first < found.size() && !"user".equals(found.get(first).getRole())) first++;
            if (first < found.size()) found = new ArrayList<>(found.subList(first, found.size()));
        }
        return new Page(found, earlier);
    }

    AiConversation create(AiConversation conversation) {
        return conversations.insert(BaobabConstants.Resources.AI_CONVERSATION, conversation);
    }

    AiConversation save(AiConversation conversation) { return conversations.save(conversation); }

    /** Adds what one call to the model used to the conversation's totals. */
    void count(AiConversation conversation, AiConfig config, long input, long output) {
        conversation.setInputTokens(sum(conversation.getInputTokens(), input));
        conversation.setOutputTokens(sum(conversation.getOutputTokens(), output));
        conversation.setProvider(config.provider());
        conversation.setModel(config.model());
        conversations.save(conversation);
    }

    void append(AiConversation conversation, int seq, String role, String status, Map<String, Object> content, @Nullable Usage used) {
        AiMessage message = new AiMessage();
        message.setConversation(conversation.getName());
        message.setRole(role);
        message.setStatus(status);
        message.setInputTokens(sum(0, used == null || used.getPromptTokens() == null ? 0 : used.getPromptTokens()));
        message.setOutputTokens(sum(0, used == null || used.getCompletionTokens() == null ? 0 : used.getCompletionTokens()));
        message.setOwner(TenantContext.requireCurrent().userId());
        content.put("seq", seq);
        AiTranscript.write(message, content);
        messages.insert(BaobabConstants.Resources.AI_MESSAGE, message);
    }

    void update(AiMessage message, String status, Map<String, Object> content) {
        message.setStatus(status);
        AiTranscript.write(message, content);
        messages.save(message);
    }

    static int lastSeq(List<AiMessage> history) { return history.isEmpty() ? 0 : AiTranscript.seq(history.getLast()); }

    /** The reply whose tool calls {@code waiting} answers. */
    static AssistantMessage askedBy(AiMessage waiting, List<AiMessage> history) {
        AiMessage reply = history.get(history.indexOf(waiting) - 1);
        return AssistantMessage.builder().parts(AiTranscript.parts(AiTranscript.read(reply))).build();
    }

    /** Answers every waiting call as "moved on", so the transcript stays valid when the user asks something new. */
    void closePending(AiConversation conversation) {
        List<AiMessage> history = messages(conversation);
        for (AiMessage message : history) {
            if (!"pending".equals(message.getStatus())) continue;
            Map<String, Object> content = AiTranscript.read(message);
            for (Map<String, Object> entry : AiTranscript.list(content, AiTranscript.APPROVALS)) {
                if (!"denied".equals(entry.get("status"))) entry.put("status", "skipped");
            }
            for (ToolCall call : askedBy(message, history).getToolCalls()) {
                AiTranscript.list(content, AiTranscript.PARTS).add(AiTranscript.part(
                        AiToolbox.result(call.id(), call.name(), AiAssistant.MOVED_ON, true)));
            }
            update(message, "done", content);
        }
    }

    Set<String> allowedReads(AiConversation conversation) {
        String text = conversation.getAllowedReads();
        return text == null || text.isBlank() ? Set.of() : new TreeSet<>(Arrays.asList(text.split("\\s*\\n\\s*")));
    }

    void allowReads(AiConversation conversation, String documentType) {
        Set<String> allowed = new TreeSet<>(allowedReads(conversation));
        allowed.add(documentType);
        conversation.setAllowedReads(String.join("\n", allowed));
        conversations.save(conversation);
    }

    /** Takes back "allow for this chat" for {@code documentType}: reading its records asks again. */
    void revokeReads(AiConversation conversation, String documentType) {
        Set<String> allowed = new TreeSet<>(allowedReads(conversation));
        if (!allowed.remove(documentType)) return;
        conversation.setAllowedReads(String.join("\n", allowed));
        conversations.save(conversation);
    }

    private List<FilterCriterion> own() {
        return List.of(new FilterCriterion("owner", SqlFilterOperator.EQ, TenantContext.requireCurrent().userId()));
    }

    private List<FilterCriterion> visible() {
        return List.of(own().get(0), new FilterCriterion("archived", SqlFilterOperator.NE, true));
    }

    private static int sum(@Nullable Integer before, long more) {
        return (int) Math.min(Integer.MAX_VALUE, Objects.requireNonNullElse(before, 0) + more);
    }
}
