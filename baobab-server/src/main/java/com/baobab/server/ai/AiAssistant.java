package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAiAgent;
import com.baobab.core.ai.BaobabAiModel;
import com.baobab.core.ai.BaobabAiProvider;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.document.AiConversation;
import com.baobab.core.document.AiMessage;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.runtime.BaobabRuntimeMode;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.ai.tools.AiRecords;
import com.baobab.server.api.AuthorizedDocumentWriter;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import io.micrometer.observation.ObservationRegistry;
import java.time.Instant;
import org.springframework.ai.chat.messages.part.TextPart;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Runs assistant conversations. One question is a loop: send the conversation to the model, run the tools it asks
 * for, send the results back, until it answers. A tool call that needs the user's approval stops the loop; the
 * conversation waits until {@link #decide} receives the user's answer for that exact call, then continues.
 *
 * <p>Everything runs as the signed-in user: callers restore the user's context first (see {@link AiController}).
 * Every data tool call is audited with the conversation, the approval and the outcome.</p>
 */
@Service
public class AiAssistant {
    static final String DENIED = "The user did not allow this.";
    static final String MOVED_ON = "The user asked something else instead of answering this request.";

    private final AiSettingsService settings;
    private final AiModels models;
    private final AiAgents agents;
    private final AiToolbox toolbox;
    private final AiChats chats;
    private final AiPrompts prompts;
    private final AiKnowledge knowledge;
    private final AiUsage usage;
    private final AiGuard guard;
    private final AiRecords records;
    private final AuthorizedDocumentWriter writer;
    private final BaobabSecurityService security;
    private final BaobabAiProperties properties;
    private final BaobabRuntimeModeGuard runtime;
    private final ObjectProvider<ObservationRegistry> observations;

    AiAssistant(AiSettingsService settings, AiModels models, AiAgents agents, AiToolbox toolbox, AiChats chats, AiPrompts prompts,
                AiKnowledge knowledge, AiUsage usage, AiGuard guard, AiRecords records, AuthorizedDocumentWriter writer,
                BaobabSecurityService security, BaobabAiProperties properties, BaobabRuntimeModeGuard runtime,
                ObjectProvider<ObservationRegistry> observations) {
        this.settings = settings;
        this.models = models;
        this.agents = agents;
        this.toolbox = toolbox;
        this.chats = chats;
        this.prompts = prompts;
        this.knowledge = knowledge;
        this.usage = usage;
        this.guard = guard;
        this.records = records;
        this.writer = writer;
        this.security = security;
        this.properties = properties;
        this.runtime = runtime;
        this.observations = observations;
    }

    // ---- What Desk asks first ----

    /** Whether the assistant is usable here, for Desk; never includes the key. */
    public Map<String, Object> status() {
        String workspace = TenantContext.requireTenantId();
        AiConfig config = settings.resolve(workspace);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("site_enabled", properties.isEnabled());
        status.put("enabled", config.enabled());
        status.put("configured", models.configured(config));
        boolean canConfigure = security.hasDocumentPermission(BaobabConstants.Resources.AI_SETTINGS, "WRITE");
        BaobabAiToolContext global = contextFor(null, null);
        status.put("can_use", security.hasDocumentPermission(BaobabConstants.Resources.AI_CONVERSATION, "CREATE"));
        status.put("can_configure", canConfigure);
        // True only when the SQL tool can really run for this person here, not merely when the right is granted.
        status.put("can_run_sql", toolbox.usable(global).containsKey("run_sql_query"));
        status.put("knowledge_files", knowledge.size());
        // Where questions and the records the assistant reads are sent, in words; never the address or key.
        status.put("processing", AiProcessing.of(config));
        if (canConfigure) {
            // Which provider, model and key source are in use is configuration detail, for the people who configure it.
            status.put("provider", config.provider());
            status.put("model", config.model());
            status.put("key_from_server", config.keyFromServer());
            status.put("providers", models.providers().stream().map(p -> Map.of("id", p.id(), "label", p.label(), "requires_api_key", p.requiresApiKey())).toList());
        }
        status.put("agents", agents.all().stream().filter(agent -> agent.available(global)).map(agent -> Map.of(
                "id", agent.id(), "label", agent.label(), "description", Objects.toString(agent.description(), ""))).toList());
        return status;
    }

    /** Lists the provider's models with the saved settings, to check the key and endpoint work. */
    public List<BaobabAiModel> checkConnection() {
        requireConfigure();
        AiConfig config = settings.resolve(TenantContext.requireTenantId());
        BaobabAiProvider provider = models.provider(config);
        return provider.models(config.connection());
    }

    // ---- Conversations ----

    /** The user's own conversations, newest first; archived ones are left out. */
    public List<AiConversation> list(String documentType, String recordName) { return chats.list(documentType, recordName); }

    /** One of the user's own conversations that is not archived. */
    public AiConversation conversation(String id) { return chats.conversation(id); }

    /** One page of the conversation for showing it, newest last. */
    public AiChats.Page page(AiConversation conversation, Instant before) {
        return chats.page(conversation, before, AiChats.RECENT);
    }

    public List<AiMessage> messages(AiConversation conversation) { return chats.messages(conversation); }

    /**
     * Removes a conversation from the user's lists. Nothing is deleted: the conversation and its messages are kept,
     * so retention stays with the deployment's own policy, and the user can no longer open or continue it.
     */
    /** The document types the user allowed reading for the whole of conversation {@code id}. */
    public Set<String> allowedReads(String id) {
        return chats.allowedReads(conversation(id));
    }

    /** Takes back an "allow for this chat": reading that type's records asks again in conversation {@code id}. */
    public Set<String> revokeReads(String id, String documentType) {
        AiConversation conversation = conversation(id);
        chats.revokeReads(conversation, documentType);
        return chats.allowedReads(conversation);
    }

    public void archive(String id) {
        AiConversation conversation = conversation(id);
        chats.closePending(conversation);
        conversation.setArchived(true);
        chats.save(conversation);
    }

    // ---- Asking and approving ----

    /**
     * Adds the user's question to a conversation (a new one when {@code conversationId} is null) and answers it.
     * Approvals still waiting in that conversation are answered as "moved on".
     */
    public void ask(String conversationId, String question, String documentType, String recordName, AiEvents events) {
        ask(conversationId, question, documentType, recordName, null, events);
    }

    /** As above, starting a new chat with {@code agent} (an {@link BaobabAiAgent#id()}), or Baobab's assistant when null. */
    public void ask(String conversationId, String question, String documentType, String recordName, String agent, AiEvents events) {
        ask(conversationId, question, documentType, recordName, agent, Map.of(), events);
    }

    /**
     * As above, for a chat beside a new record: {@code draft} holds the form's unsaved values, shown to the model for
     * this question only, without hidden or unknown fields.
     */
    public void ask(String conversationId, String question, String documentType, String recordName, String agent,
                    Map<String, Object> draft, AiEvents events) {
        String text = question == null ? "" : question.strip();
        if (text.isEmpty()) throw new BaobabValidationException("Type a question.");
        if (text.length() > 20_000) throw new BaobabValidationException("The question is too long.");
        AiConfig config = models.ready();
        AiConversation conversation;
        if (conversationId == null) {
            conversation = start(text, documentType, recordName, agent, config);
        } else {
            conversation = conversation(conversationId);
            chats.closePending(conversation);
        }
        events.conversation(conversation.getName(), conversation.getTitle());
        chats.append(conversation, AiChats.lastSeq(messages(conversation)) + 1, "user", "done", AiTranscript.of(List.of(TextPart.of(text))), null);
        String suspicious = AiGuard.suspicious(text);
        if (suspicious != null) {
            guard.alert("suspicious", conversation.getName(), AuditOutcome.CHALLENGED,
                    Map.of("source", "question", "match", AiGuard.excerpt(suspicious), "excerpt", AiGuard.excerpt(text)));
        }
        respond(conversation, config, draft == null ? Map.of() : draft, events);
    }

    /**
     * Moves the user's chat about a new record onto that record once it is saved, so it continues beside the record.
     * Only a chat about a new record of the same document type moves, and only onto a record the user may read.
     */
    public AiConversation attach(String conversationId, String recordName) {
        AiConversation conversation = conversation(conversationId);
        if (!"draft".equals(conversation.getMode()) || conversation.getDocumentType() == null) {
            throw new BaobabValidationException("Only a chat about a new record can move onto the saved record.");
        }
        if (recordName == null || recordName.isBlank()) throw new BaobabValidationException("Name the saved record.");
        writer.require(conversation.getDocumentType(), "READ");
        writer.find(conversation.getDocumentType(), recordName)
                .orElseThrow(() -> new BaobabNotFoundException(conversation.getDocumentType(), recordName));
        conversation.setMode("record");
        conversation.setRecordName(recordName);
        return chats.save(conversation);
    }

    /** Records that the user applied suggested values {@code proposal} (its tool call id) to the form. */
    public void applied(String conversationId, String proposal) {
        AiConversation conversation = conversation(conversationId);
        for (AiMessage message : messages(conversation)) {
            Map<String, Object> content = AiTranscript.read(message);
            for (Map<String, Object> entry : AiTranscript.list(content, AiTranscript.PROPOSALS)) {
                if (proposal.equals(entry.get("id"))) {
                    entry.put("applied", true);
                    chats.update(message, message.getStatus(), content);
                    return;
                }
            }
        }
        throw new BaobabNotFoundException("Suggested values", proposal);
    }

    /**
     * The user's answer to a waiting tool call: {@code allow}, {@code allow_chat} (reads of that document type are
     * allowed for the rest of the conversation) or {@code deny}. Continues the answer once no call is waiting.
     */
    public void decide(String conversationId, String callId, String decision, AiEvents events) {
        if (!Set.of("allow", "allow_chat", "deny").contains(decision)) throw new BaobabValidationException("Answer allow, allow_chat or deny.");
        AiConfig config = models.ready();
        AiConversation conversation = conversation(conversationId);
        events.conversation(conversation.getName(), conversation.getTitle());
        List<AiMessage> history = messages(conversation);
        AiMessage waiting = history.stream().filter(m -> "pending".equals(m.getStatus())).reduce((a, b) -> b)
                .orElseThrow(() -> new BaobabValidationException("Nothing is waiting for an answer in this conversation."));
        Map<String, Object> content = AiTranscript.read(waiting);
        List<Map<String, Object>> approvals = AiTranscript.list(content, AiTranscript.APPROVALS);
        Map<String, Object> entry = approvals.stream()
                .filter(asked -> callId.equals(asked.get("call_id")) && "pending".equals(asked.get("status"))).findFirst()
                .orElseThrow(() -> new BaobabValidationException("This request was already answered."));
        boolean denied = decision.equals("deny");
        entry.put("status", denied ? "denied" : "allowed");
        entry.put("answer", decision);
        // Saved before anything runs: a second answer to the same question finds it answered.
        chats.update(waiting, "pending", content);
        if (denied) {
            denied(conversation, entry, history, approvals);
        } else if (decision.equals("allow_chat") && "READ".equals(entry.get("kind")) && entry.get("document_type") != null) {
            chats.allowReads(conversation, (String) entry.get("document_type"));
        }
        // The model gets the results of one reply together, so its calls run once every question is answered.
        if (approvals.stream().anyMatch(asked -> "pending".equals(asked.get("status")))) {
            events.done(Map.of(), true);
            return;
        }
        Map<String, String> answers = new HashMap<>();
        approvals.forEach(asked -> answers.put((String) asked.get("call_id"), (String) asked.get("answer")));
        answer(conversation, config, events, AiChats.lastSeq(history)).resume(AiChats.askedBy(waiting, history), waiting, content, answers);
        respond(conversation, config, Map.of(), events);
    }

    private void denied(AiConversation conversation, Map<String, Object> entry, List<AiMessage> history, List<Map<String, Object>> approvals) {
        toolbox.record(entry, "denied", AuditOutcome.DENIED, conversation.getName(), null);
        AiMessage waiting = history.getLast();
        long denials = history.stream().filter(message -> message != waiting).map(AiTranscript::read)
                .flatMap(content -> AiTranscript.list(content, AiTranscript.APPROVALS).stream()).filter(AiAssistant::refused).count()
                + approvals.stream().filter(AiAssistant::refused).count();
        if (denials == AiGuard.DENIAL_LIMIT) {
            guard.alert("repeated_denial", conversation.getName(), AuditOutcome.DENIED, Map.of("denials", denials,
                    "tool", entry.get("tool"), "summary", Objects.toString(entry.get("summary"), "")));
        }
    }

    private static boolean refused(Map<String, Object> asked) { return "denied".equals(asked.get("status")); }

    // ---- Answering ----

    private void respond(AiConversation conversation, AiConfig config, Map<String, Object> draft, AiEvents events) {
        BaobabAiProvider provider = models.provider(config);
        List<AiMessage> history = messages(conversation);
        LeakGate gate = new LeakGate(guard, prompts.rules(), events::text);
        answer(conversation, config, events, AiChats.lastSeq(history)).run(
                new StreamedReplies(models.model(config), provider::explain, gate, events::stopped, gate::finish),
                observations.getIfAvailable(() -> ObservationRegistry.NOOP),
                prompts.messages(conversation, context(conversation), config, draft, history));
    }

    private AiAnswer answer(AiConversation conversation, AiConfig config, AiEvents events, int lastSeq) {
        BaobabAiToolContext context = context(conversation);
        BaobabAiAgent agent = agents.of(conversation, context);
        Map<String, ToolCallback> tools = toolbox.usable(context);
        tools.keySet().removeIf(name -> !agent.offers(name));
        return new AiAnswer(chats, prompts, toolbox, usage, guard, new AiAnswer.Setting(conversation, context, config, tools, events), lastSeq);
    }

    /** The tools agent {@code id} can use for the person asking, by name and description, in name order. */
    public List<Map<String, String>> agentTools(String id) {
        BaobabAiToolContext context = contextFor(null, null);
        BaobabAiAgent agent = agents.find(id, context);
        return toolbox.usable(context).values().stream().filter(tool -> agent.offers(AiToolbox.name(tool)))
                .map(tool -> Map.of("name", AiToolbox.name(tool), "description",
                        Objects.requireNonNullElse(tool.getToolDefinition().description(), "")))
                .toList();
    }

    // ---- Helpers ----

    private void requireConfigure() {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.AI_SETTINGS, "WRITE")) {
            throw new BaobabPermissionDeniedException("Not permitted to change AI Settings");
        }
    }

    private BaobabAiToolContext contextFor(String documentType, String recordName) {
        return new BaobabAiToolContext(null, documentType, recordName, runtime.mode() == BaobabRuntimeMode.BUILDER);
    }

    private BaobabAiToolContext context(AiConversation conversation) {
        return new BaobabAiToolContext(conversation.getName(), conversation.getDocumentType(), conversation.getRecordName(),
                runtime.mode() == BaobabRuntimeMode.BUILDER);
    }

    private AiConversation start(String question, String documentType, String recordName, String agent, AiConfig config) {
        AiConversation conversation = new AiConversation();
        conversation.setAgent(agent == null ? BaobabAiAgent.DEFAULT : agent);
        String title = question.replaceAll("\\s+", " ");
        conversation.setTitle(title.length() > 80 ? title.substring(0, 79) + "…" : title);
        if (documentType != null && recordName != null) {
            writer.require(documentType, "READ");
            writer.find(documentType, recordName).orElseThrow(() -> new BaobabNotFoundException(documentType, recordName));
            conversation.setMode("record");
            conversation.setDocumentType(documentType);
            conversation.setRecordName(recordName);
        } else if (documentType != null) {
            writer.require(documentType, "CREATE");
            conversation.setMode("draft");
            conversation.setDocumentType(records.requireReadable(documentType));
        } else {
            conversation.setMode("global");
        }
        conversation.setProvider(config.provider());
        conversation.setModel(config.model());
        conversation.setInputTokens(0);
        conversation.setOutputTokens(0);
        conversation.setOwner(TenantContext.requireCurrent().userId());
        agents.of(conversation, contextFor(documentType, recordName)); // refuses unknown or unavailable agents before saving
        return chats.create(conversation);
    }
}
