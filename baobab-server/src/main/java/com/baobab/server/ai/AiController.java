package com.baobab.server.ai;

import com.baobab.core.document.AiConversation;
import com.baobab.core.document.AiMessage;
import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.exception.BaobabException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.RejectedExecutionException;

/**
 * The assistant API Desk uses. Answers stream as server-sent events: {@code conversation}, {@code text},
 * {@code activity}, {@code approval}, {@code proposal}, {@code done} and {@code error}, each with a JSON body.
 *
 * <p>Work runs on a small, bounded pool as the signed-in user, never as the framework. There is no endpoint that
 * writes conversations directly; the generic document API treats them as read-only.</p>
 */
@RestController
@RequestMapping("/api/ai")
public class AiController {
    private static final Logger log = LoggerFactory.getLogger(AiController.class);
    private static final long STREAM_TIMEOUT = Duration.ofMinutes(10).toMillis();

    private final AiAssistant assistant;
    private final AiUsage usage;
    private final BaobabSecurityService security;
    private final ThreadPoolTaskExecutor executor;

    public AiController(AiAssistant assistant, AiUsage usage, BaobabSecurityService security, BaobabAiProperties properties) {
        this.assistant = assistant;
        this.usage = usage;
        this.security = security;
        this.executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("baobab-ai-");
        executor.setCorePoolSize(Math.max(1, properties.getConcurrentRequests()));
        executor.setMaxPoolSize(Math.max(1, properties.getConcurrentRequests()));
        executor.setQueueCapacity(Math.max(1, properties.getConcurrentRequests()) * 2);
        executor.initialize();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return assistant.status();
    }

    /** The tools an agent can use for the person asking: what a chat with it may do on their behalf. */
    @GetMapping("/agents/{agent}/tools")
    public Map<String, Object> agentTools(@PathVariable String agent) {
        return Map.of("agent", agent, "tools", assistant.agentTools(agent));
    }

    /** Checks the saved provider settings by listing the models the key can use. Administrators only. */
    @PostMapping("/check")
    public Map<String, Object> check() {
        return Map.of("ok", true, "models", assistant.checkConnection());
    }

    /** Tokens used this month, per user. Administrators only; conversation text stays private. */
    @GetMapping("/usage")
    public Map<String, Object> usage() {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.AI_SETTINGS, "WRITE")) {
            throw new BaobabPermissionDeniedException("Not permitted to see assistant usage");
        }
        String workspace = TenantContext.requireTenantId();
        return Map.of("workspace", workspace, "this_month", usage.workspaceThisMonth(workspace), "by_user", usage.byUserThisMonth(workspace));
    }

    @GetMapping("/conversations")
    public List<Map<String, Object>> conversations(@RequestParam(name = "document_type", required = false) String documentType,
                                                   @RequestParam(name = "record_name", required = false) String recordName) {
        return assistant.list(blank(documentType), blank(recordName)).stream().map(AiController::summary).toList();
    }

    /**
     * The conversation with its newest messages, at most 200. {@code earlier} says older ones exist; pass the
     * {@code before} it gives to read the page before.
     */
    @GetMapping("/conversations/{id}")
    public Map<String, Object> conversation(@PathVariable String id,
                                            @RequestParam(name = "before", required = false) Instant before) {
        AiConversation conversation = assistant.conversation(id);
        AiChats.Page page = assistant.page(conversation, before);
        List<Map<String, Object>> shown = new ArrayList<>();
        for (AiMessage message : page.messages()) shown.addAll(view(message));
        Map<String, Object> result = new LinkedHashMap<>(summary(conversation));
        result.put("messages", shown);
        result.put("earlier", page.earlier());
        if (page.earlier() && !page.messages().isEmpty()) result.put("before", page.messages().getFirst().getCreatedAt());
        result.put("allowed_reads", assistant.allowedReads(id));
        return result;
    }

    /** Takes back "allow for this chat" for one document type; reading its records asks again. */
    @DeleteMapping("/conversations/{id}/allowed-reads/{documentType}")
    public Map<String, Object> revokeReads(@PathVariable String id, @PathVariable String documentType) {
        return Map.of("allowed_reads", assistant.revokeReads(id, documentType));
    }

    /** Removes a conversation from the user's lists. It and its messages are kept. */
    @PostMapping("/conversations/{id}/archive")
    public ResponseEntity<Void> archive(@PathVariable String id) {
        assistant.archive(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * Body: {@code message}, and either {@code conversation} or, to start a chat beside a form, {@code document_type}
     * with the saved record's {@code record_name}, or without it for a new record. A new chat may name an
     * {@code agent}; Baobab's assistant answers otherwise. {@code draft} carries a new record's unsaved form values.
     */
    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@RequestBody Map<String, Object> body) {
        String conversation = blank(text(body, "conversation"));
        String message = text(body, "message");
        String documentType = blank(text(body, "document_type"));
        String recordName = blank(text(body, "record_name"));
        String agent = blank(text(body, "agent"));
        Map<String, Object> draft = body.get("draft") instanceof Map<?, ?> values ? castMap(values) : Map.of();
        return stream(events -> assistant.ask(conversation, message, documentType, recordName, agent, draft, events));
    }

    /** Body: {@code record_name}. Moves a chat about a new record onto that record once it is saved. */
    @PostMapping("/conversations/{id}/record")
    public Map<String, Object> attach(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return summary(assistant.attach(id, text(body, "record_name")));
    }

    /** Marks suggested values as applied to the form, so the chat shows them as applied when reopened. */
    @PostMapping("/conversations/{id}/proposals/{proposal}/applied")
    public ResponseEntity<Void> applied(@PathVariable String id, @PathVariable String proposal) {
        assistant.applied(id, proposal);
        return ResponseEntity.noContent().build();
    }

    /** Body: {@code call_id} and {@code decision} ({@code allow}, {@code allow_chat} or {@code deny}). */
    @PostMapping(value = "/conversations/{id}/approvals", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter approve(@PathVariable String id, @RequestBody Map<String, Object> body) {
        String callId = text(body, "call_id");
        String decision = text(body, "decision");
        return stream(events -> assistant.decide(id, callId, decision, events));
    }

    private SseEmitter stream(Consumer<AiEvents> work) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT);
        SseEvents events = new SseEvents(emitter);
        AiRequestContext context = AiRequestContext.capture();
        try {
            executor.execute(() -> context.run(() -> {
                try {
                    work.accept(events);
                } catch (BaobabException failure) {
                    events.error(failure.getErrorCode(), failure.getMessage());
                } catch (RuntimeException failure) {
                    log.error("Assistant request failed", failure);
                    events.error(BaobabErrors.ASSISTANT_FAILED.code(), "The assistant could not answer. Try again in a moment.");
                } finally {
                    emitter.complete();
                }
            }));
        } catch (RejectedExecutionException busy) {
            events.error(BaobabErrors.ASSISTANT_FAILED.code(), "The assistant is busy. Try again in a moment.");
            emitter.complete();
        }
        return emitter;
    }

    /** What Desk shows for one stored message: user and assistant text, tool activity, approvals and proposals. */
    static List<Map<String, Object>> view(AiMessage message) {
        Map<String, Object> content = AiTranscript.read(message);
        List<Map<String, Object>> shown = new ArrayList<>();
        String text = AiTranscript.text(content);
        if ("user".equals(message.getRole()) || "assistant".equals(message.getRole())) {
            if (!text.isBlank()) shown.add(Map.of("role", message.getRole(), "text", text));
        }
        for (Map<String, Object> activity : AiTranscript.list(content, "activity")) shown.add(Map.of("role", "activity", "summary", activity.getOrDefault("summary", "")));
        for (Map<String, Object> approval : AiTranscript.list(content, "approvals")) {
            Map<String, Object> entry = new LinkedHashMap<>(approval);
            entry.put("role", "approval");
            shown.add(entry);
        }
        for (Map<String, Object> proposal : AiTranscript.list(content, "proposals")) {
            Map<String, Object> entry = new LinkedHashMap<>(proposal);
            entry.put("role", "proposal");
            shown.add(entry);
        }
        return shown;
    }

    private static Map<String, Object> summary(AiConversation conversation) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("id", conversation.getName());
        summary.put("title", conversation.getTitle());
        summary.put("mode", conversation.getMode());
        summary.put("document_type", conversation.getDocumentType());
        summary.put("record_name", conversation.getRecordName());
        summary.put("modified_at", conversation.getModifiedAt());
        summary.put("input_tokens", conversation.getInputTokens());
        summary.put("output_tokens", conversation.getOutputTokens());
        return summary;
    }

    private static String text(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        return value == null ? null : value.toString();
    }

    private static String blank(String value) { return value == null || value.isBlank() ? null : value.trim(); }

    /** Sends events; once the browser has gone away, further events are dropped quietly. */
    static final class SseEvents implements AiEvents {
        private final SseEmitter emitter;
        private volatile boolean closed;
        private volatile long lastProbe = System.nanoTime();

        SseEvents(SseEmitter emitter) {
            this.emitter = emitter;
            emitter.onCompletion(() -> closed = true);
            emitter.onTimeout(() -> closed = true);
            emitter.onError(gone -> closed = true);
        }

        /** Asked before each model step and tool: a comment line finds out whether the browser is still there. */
        @Override public boolean stopped() {
            if (closed) return true;
            // Text being sent finds a closed connection by itself; between texts, look at most once a second.
            long now = System.nanoTime();
            if (now - lastProbe < 1_000_000_000L) return false;
            lastProbe = now;
            try {
                emitter.send(SseEmitter.event().comment("working"));
            } catch (IOException | IllegalStateException gone) {
                closed = true;
            }
            return closed;
        }

        private void send(String name, Object data) {
            if (closed) return;
            try {
                emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException gone) {
                closed = true;
            }
        }

        public void conversation(String id, String title) { send("conversation", Map.of("id", id, "title", Objects.toString(title, ""))); }
        public void text(String delta) { send("text", Map.of("text", delta)); }
        public void activity(String tool, String summary) { send("activity", Map.of("tool", tool, "summary", Objects.toString(summary, tool))); }
        public void approval(Map<String, Object> approval) { send("approval", approval); }
        public void redact(String text) { send("redact", Map.of("text", text)); }
        public void proposal(Map<String, Object> proposal) { send("proposal", proposal); }
        public void done(Map<String, Object> usage, boolean waiting) { send("done", Map.of("usage", usage, "waiting", waiting)); }
        public void error(String code, String message) { send("error", Map.of("code", code, "message", Objects.toString(message, ""))); }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> values) { return (Map<String, Object>) values; }
}
