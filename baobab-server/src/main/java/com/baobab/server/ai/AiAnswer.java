package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.document.AiConversation;
import com.baobab.core.document.AiMessage;
import com.baobab.core.security.TenantContext;
import com.baobab.server.ai.tools.FormTools;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.LinkedHashMap;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.messages.part.MessagePart;
import org.springframework.ai.chat.messages.part.TextPart;
import org.springframework.ai.chat.messages.part.ToolResultPart;
import org.springframework.ai.chat.metadata.FinishReasonCategory;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallConfirmationRequiredException;
import org.springframework.ai.model.tool.ToolCallDecisions;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One answer. Spring AI's {@link ToolCallingAdvisor} runs the loop: ask the model, run the tools it asks for, ask
 * again. This class stores and counts each step as it happens, so an answer can stop for the user's approval and
 * continue in a later request, and keeps the loop within the assistant's rules.
 */
final class AiAnswer implements ToolCallingManager {
    static final String CUT_OFF = "Not run: the reply reached the length limit before this call was complete. Try again with smaller input.";
    static final String DECLINED = "Not run: the model declined to continue.";
    private static final String STOPPED = "Stopped with the rest of the answer.";

    /** What an answer works with: the same for every step. */
    record Setting(AiConversation conversation, BaobabAiToolContext context, AiConfig config, Map<String, ToolCallback> tools,
                   AiEvents events) {}

    private final AiChats chats;
    private final AiPrompts prompts;
    private final AiToolbox toolbox;
    private final AiUsage usage;
    private final AiGuard guard;
    private final Setting now;
    private final String workspace = TenantContext.requireTenantId();
    private final String user = TenantContext.requireCurrent().userId();
    private int seq;
    private long inputTokens;
    private long outputTokens;
    private long cachedTokens;
    /** Tokens reserved for the step on its way to the model; settled when it answers. */
    private long reserved;
    /** An answer's steps stop starting after this, however many the model asks for (it streams on one request). */
    static final Duration RUN_LIMIT = Duration.ofMinutes(10);
    private final long deadline = System.nanoTime() + RUN_LIMIT.toNanos();

    /** @param lastSeq the number of the conversation's latest message */
    AiAnswer(AiChats chats, AiPrompts prompts, AiToolbox toolbox, AiUsage usage, AiGuard guard, Setting setting, int lastSeq) {
        this.chats = chats;
        this.prompts = prompts;
        this.seq = lastSeq;
        this.toolbox = toolbox;
        this.usage = usage;
        this.guard = guard;
        this.now = setting;
    }

    /** Answers the conversation in {@code messages}, streaming to the setting's events. */
    void run(ChatModel model, ObservationRegistry observations, List<Message> messages) {
        ChatResponse last;
        try {
            last = ChatClient.create(model, observations).prompt().messages(messages)
                    .tools(now.tools().values().toArray()).advisors(new Steps()).call().chatResponse();
        } catch (Repeating stopped) {
            now.events().text("\n\nI stopped because I kept repeating the same step. Tell me what to change and I'll try differently.");
            now.events().done(used(), false);
            return;
        } catch (AiStopped stopped) {
            // What was used so far is counted; the rest of the answer never starts. The provider already had the stopped
            // step's request, so its estimate stays counted rather than being given back.
            if (reserved != 0) {
                chats.count(now.conversation(), now.config(), reserved, 0);
                inputTokens += reserved;
                reserved = 0;
            }
            now.events().text(stopped.timeLimit ? "\n\n(Stopped: this answer reached its time limit.)" : "\n\n(Stopped.)");
            now.events().done(used(), false);
            return;
        } finally {
            // A step the provider failed before answering gives back what it reserved.
            if (reserved != 0) {
                usage.add(workspace, user, -reserved);
                reserved = 0;
            }
        }
        if (is(last, FinishReasonCategory.FILTERED)) {
            now.events().text("\n\nThe model declined to answer this.");
        } else if (is(last, FinishReasonCategory.TRUNCATED)) {
            now.events().text("\n\n(The answer was cut off because it reached the length limit.)");
        }
        now.events().done(used(), ToolCallDecisions.isAwaitingDecision(last));
    }

    private Map<String, Object> used() {
        return Map.of("input_tokens", inputTokens, "output_tokens", outputTokens, "cached_input_tokens", cachedTokens);
    }

    private static boolean is(ChatResponse response, FinishReasonCategory category) {
        return response != null && response.hasFinishReasonCategory(category);
    }

    /** Spring AI's loop with Baobab's checks around each call to the model. */
    private final class Steps extends ToolCallingAdvisor {

        Steps() {
            // A model that declined gets no further turn, whatever else it asked for.
            super(AiAnswer.this, reply -> reply != null && reply.hasToolCalls() && !is(reply, FinishReasonCategory.FILTERED),
                    DEFAULT_ORDER, true);
        }

        @Override
        protected ChatClientRequest doBeforeCall(ChatClientRequest request, CallAdvisorChain chain) {
            stopIfAsked();
            Prompt prompt = request.prompt();
            // Each step's whole request is kept to its budget: results gathered in this answer are shortened, oldest first.
            List<Message> fitted = AiMemory.fit(prompt.getInstructions());
            if (fitted != prompt.getInstructions()) {
                prompt = new Prompt(fitted, prompt.getOptions());
                request = request.mutate().prompt(prompt).build();
            }
            // The step's likely size is reserved before it is sent, on every server's shared counters; the answer settles it.
            reserved = AiMemory.estimateTokens(fitted);
            usage.reserve(now.config(), workspace, user, reserved);
            if (callsSoFar(prompt.getInstructions()).size() < now.config().maxToolCalls()
                    || !(prompt.getOptions() instanceof ToolCallingChatOptions options)) {
                return request;
            }
            // No tools left to ask for, so the model answers with what it has.
            return request.mutate().prompt(new Prompt(prompt.getInstructions(), options.mutate().toolCallbacks(List.of()).build())).build();
        }

        @Override
        protected ChatClientResponse doAfterCall(ChatClientResponse response, CallAdvisorChain chain) {
            ChatResponse said = Objects.requireNonNull(response.chatResponse());
            count(said.getMetadata().getUsage());
            Generation first = said.getResult();
            AssistantMessage reply = first == null ? new AssistantMessage("") : first.getOutput();
            AssistantMessage kept = withoutLeaks(reply);
            Map<String, Object> content = AiTranscript.of(kept.getParts());
            content.put("usage", stepUsage(said));
            chats.append(now.conversation(), ++seq, "assistant", "done", content, said.getMetadata().getUsage());
            if (reply.hasToolCalls() && is(said, FinishReasonCategory.FILTERED)) {
                // The provider refuses a conversation with unanswered calls, so each still gets a result.
                save(reply.getToolCalls().stream().map(call -> AiToolbox.result(call.id(), call.name(), DECLINED, true)).toList());
            }
            return kept == reply ? response : response.mutate().chatResponse(ChatResponse.builder().from(said)
                    .generations(List.of(new Generation(kept, first.getMetadata()))).build()).build();
        }
    }

    /**
     * What one model step used, kept on its message so usage can be checked against the provider's own records: the
     * provider and model asked for, the model that answered, and input, output and cached input tokens as reported.
     */
    private Map<String, Object> stepUsage(ChatResponse said) {
        Usage used = said.getMetadata().getUsage();
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("provider", now.config().provider());
        step.put("model", now.config().model());
        if (said.getMetadata().getModel() != null && !said.getMetadata().getModel().isBlank()) step.put("answered_by", said.getMetadata().getModel());
        step.put("input_tokens", used == null || used.getPromptTokens() == null ? 0 : used.getPromptTokens());
        step.put("output_tokens", used == null || used.getCompletionTokens() == null ? 0 : used.getCompletionTokens());
        step.put("cached_input_tokens", used == null || used.getCacheReadInputTokens() == null ? 0 : used.getCacheReadInputTokens());
        step.put("reported", used != null && used.getTotalTokens() != null && used.getTotalTokens() > 0);
        return step;
    }

    private void count(Usage used) {
        long in = used == null || used.getPromptTokens() == null ? 0 : used.getPromptTokens();
        long out = used == null || used.getCompletionTokens() == null ? 0 : used.getCompletionTokens();
        inputTokens += in;
        outputTokens += out;
        cachedTokens += used == null || used.getCacheReadInputTokens() == null ? 0 : used.getCacheReadInputTokens();
        usage.add(workspace, user, in + out - reserved);
        reserved = 0;
        chats.count(now.conversation(), now.config(), in, out);
    }

    /** The reply, or one with its text withheld when it repeats the instructions. */
    private AssistantMessage withoutLeaks(AssistantMessage reply) {
        String text = Objects.toString(reply.getText(), "");
        if (!guard.leaks(text, prompts.rules())) return reply;
        // The text already streamed is replaced in Desk and never stored, so it cannot be read back later.
        now.events().redact(AiGuard.WITHHELD);
        guard.alert("instructions_leak", now.conversation().getName(), AuditOutcome.DENIED, Map.of("length", text.length()));
        List<MessagePart> kept = new ArrayList<>();
        kept.add(TextPart.of(AiGuard.WITHHELD));
        reply.getParts().stream().filter(part -> !(part instanceof TextPart)).forEach(kept::add);
        return AssistantMessage.builder().parts(kept).properties(reply.getMetadata()).build();
    }

    // ---- The tools of one reply ----

    @Override
    public List<ToolDefinition> resolveToolDefinitions(ToolCallingChatOptions options) {
        return options.getToolCallbacks() == null ? List.of() : options.getToolCallbacks().stream().map(ToolCallback::getToolDefinition).toList();
    }

    @Override
    public ToolExecutionResult executeToolCalls(Prompt prompt, ChatResponse response) {
        AssistantMessage reply = response.getResults().stream().map(Generation::getOutput).filter(AssistantMessage::hasToolCalls)
                .findFirst().orElseThrow();
        List<ToolCall> calls = reply.getToolCalls();
        if (is(response, FinishReasonCategory.TRUNCATED)) {
            // A call that was cut off may carry incomplete input, so it is never run.
            return finished(prompt, reply, save(calls.stream().map(call -> AiToolbox.result(call.id(), call.name(), CUT_OFF, true)).toList()));
        }
        List<String> before = callsSoFar(prompt.getInstructions());
        stopRepeats(before, calls);

        List<AiToolbox.Request> requests = requests(reply);
        Map<String, Object> content = AiTranscript.empty();
        List<String> waiting = new ArrayList<>();
        for (AiToolbox.Request request : requests) {
            if (answer(request) != null) continue;
            Map<String, Object> entry = request.entry();
            entry.put("status", "pending");
            AiTranscript.list(content, AiTranscript.APPROVALS).add(entry);
            waiting.add(request.id());
        }
        if (!waiting.isEmpty()) {
            // How each call the user is not asked about stands now. When they answer, a call runs only if it stood the
            // same way then: one refused now (say, a record that does not exist yet) is never run later without a card.
            Map<String, Object> prepared = new LinkedHashMap<>();
            for (AiToolbox.Request request : requests) {
                if (waiting.contains(request.id())) continue;
                prepared.put(request.id(), request.refusal() != null ? "refused" : answer(request));
            }
            content.put(AiTranscript.PREPARED, prepared);
            // The calls this answer may still make, so approving a batch never runs more than the limit allows.
            content.put(CALLS_LEFT, Math.max(0, now.config().maxToolCalls() - before.size()));
            chats.append(now.conversation(), ++seq, "tool", "pending", content, null);
            AiTranscript.list(content, AiTranscript.APPROVALS).forEach(now.events()::approval);
            throw new ToolCallConfirmationRequiredException(waiting);
        }
        int left = now.config().maxToolCalls() - before.size();
        List<ToolResultPart> results = new ArrayList<>();
        for (AiToolbox.Request request : requests) {
            results.add(left-- <= 0 ? AiToolbox.result(request.call().id(), request.name(), USED_ALL_CALLS, true)
                    : isStopped() ? AiToolbox.result(request.call().id(), request.name(), NOT_STARTED, true)
                    : run(request, answer(request), content));
        }
        results.forEach(result -> AiTranscript.list(content, AiTranscript.PARTS).add(AiTranscript.part(result)));
        chats.append(now.conversation(), ++seq, "tool", "done", content, null);
        return finished(prompt, reply, results);
    }

    /**
     * Runs the calls of {@code reply} once the user has answered every question in {@code waiting}, and completes
     * that message.
     *
     * @param answers the user's answer for each call that was asked about
     */
    void resume(AssistantMessage reply, AiMessage waiting, Map<String, Object> content, Map<String, String> answers) {
        Map<?, ?> prepared = content.get(AiTranscript.PREPARED) instanceof Map<?, ?> stood ? stood : Map.of();
        int left = content.get(CALLS_LEFT) instanceof Number number ? number.intValue() : now.config().maxToolCalls();
        for (AiToolbox.Request request : requests(reply)) {
            if (left <= 0 || isStopped()) {
                AiTranscript.list(content, AiTranscript.PARTS).add(AiTranscript.part(AiToolbox.result(request.call().id(), request.name(),
                        left <= 0 ? USED_ALL_CALLS : NOT_STARTED, true)));
                continue;
            }
            Map<String, Object> asked = AiTranscript.list(content, AiTranscript.APPROVALS).stream()
                    .filter(entry -> request.id().equals(entry.get("call_id"))).findFirst().orElse(null);
            ToolResultPart result;
            if (asked != null) {
                // A call the user was asked about runs with the values its card pinned, not ones worked out now.
                String answer = answers.getOrDefault(request.id(), "deny");
                result = answer.equals("deny") ? AiToolbox.result(request.call().id(), request.name(), AiAssistant.DENIED, true)
                        : run(request.pinnedBy(asked), answer, content);
                if (!answer.equals("deny")) left--;
            } else {
                // Not asked about: it runs only if it needed no card then and still needs none now.
                String then = prepared.get(request.id()) instanceof String stood ? stood : "refused";
                String nowAnswer = request.refusal() != null ? "refused" : answer(request);
                boolean runs = !then.equals("refused") && then.equals(nowAnswer);
                result = runs ? run(request, nowAnswer, content)
                        : AiToolbox.result(request.call().id(), request.name(),
                                "Not run: this call could not be checked when the user was asked, so it needs asking again.", true);
                if (runs) left--;
            }
            AiTranscript.list(content, AiTranscript.PARTS).add(AiTranscript.part(result));
        }
        chats.update(waiting, "done", content);
    }

    static final String CALLS_LEFT = "calls_left";
    static final String USED_ALL_CALLS = "Not run: this answer used all its tool calls. Answer with what you have.";
    static final String NOT_STARTED = "Not run: the answer was stopped.";

    private boolean isStopped() {
        return now.events().stopped() || System.nanoTime() > deadline;
    }

    /** Before each step: the person stopped the answer or went away, or it ran out of time. */
    private void stopIfAsked() {
        if (now.events().stopped()) throw new AiStopped(false);
        if (System.nanoTime() > deadline) throw new AiStopped(true);
    }

    private List<AiToolbox.Request> requests(AssistantMessage reply) {
        List<String> ids = ToolCallDecisions.toolCallKeys(reply);
        List<AiToolbox.Request> requests = new ArrayList<>();
        for (ToolCall call : reply.getToolCalls()) {
            requests.add(toolbox.prepare(ids.get(requests.size()), call, now.tools(), now.context()));
        }
        return requests;
    }

    /** Why {@code request} may run without asking the user, or null when it may not. */
    private String answer(AiToolbox.Request request) {
        BaobabAiApproval approval = request.approval();
        if (approval.kind() == BaobabAiApproval.Kind.NONE) return "not_needed";
        // A read across document types, such as My approvals, has no type to allow for the chat, so it asks each time.
        return approval.kind() == BaobabAiApproval.Kind.READ && approval.documentType() != null
                && chats.allowedReads(now.conversation()).contains(approval.documentType())
                ? "allowed_for_chat" : null;
    }

    private ToolResultPart run(AiToolbox.Request request, String answer, Map<String, Object> content) {
        if (request.refusal() == null) now.events().activity(request.name(), request.summary());
        ToolResultPart result = toolbox.run(request, answer, now.context(), now.conversation().getName());
        if (request.refusal() == null && !answer.startsWith("allow_") && !answer.equals("allow")) {
            AiTranscript.list(content, AiTranscript.ACTIVITY).add(Map.of("tool", request.name(), "summary", request.summary()));
        }
        if (FormTools.NAME.equals(request.name()) && !result.isError()) {
            Map<String, Object> proposal = prompts.proposal(request.id(), now.context().documentType(), request.input());
            AiTranscript.list(content, AiTranscript.PROPOSALS).add(proposal);
            now.events().proposal(proposal);
        }
        return result;
    }

    /** Ends the answer when the model asks for the very same thing again and again. */
    private void stopRepeats(List<String> before, List<ToolCall> calls) {
        Map<String, Integer> times = new HashMap<>();
        before.forEach(call -> times.merge(call, 1, Integer::sum));
        ToolCall repeated = null;
        for (ToolCall call : calls) {
            if (times.merge(AiGuard.signature(call), 1, Integer::sum) >= AiGuard.REPEAT_LIMIT) repeated = call;
        }
        if (repeated == null) return;
        int count = times.get(AiGuard.signature(repeated));
        guard.alert("repeated_action", now.conversation().getName(), AuditOutcome.DENIED,
                Map.of("tool", repeated.name(), "times", count, "input", AiGuard.excerpt(Objects.toString(repeated.arguments(), ""))));
        save(calls.stream().map(call -> AiToolbox.result(call.id(), call.name(), STOPPED, true)).toList());
        throw new Repeating();
    }

    /** The calls made since the user's latest question. */
    private static List<String> callsSoFar(List<Message> messages) {
        List<String> calls = new ArrayList<>();
        for (Message message : messages) {
            if (message instanceof UserMessage) calls.clear();
            else if (message instanceof AssistantMessage reply) reply.getToolCalls().forEach(call -> calls.add(AiGuard.signature(call)));
        }
        return calls;
    }

    private List<ToolResultPart> save(List<ToolResultPart> results) {
        chats.append(now.conversation(), ++seq, "tool", "done", AiTranscript.of(results), null);
        return results;
    }

    private static ToolExecutionResult finished(Prompt prompt, AssistantMessage reply, List<ToolResultPart> results) {
        List<Message> history = new ArrayList<>(prompt.getInstructions());
        history.add(reply);
        history.add(ToolResponseMessage.builder().results(results).build());
        return ToolExecutionResult.builder().conversationHistory(history).build();
    }

    private static final class Repeating extends RuntimeException {
        Repeating() { super(null, null, false, false); }
    }
}
