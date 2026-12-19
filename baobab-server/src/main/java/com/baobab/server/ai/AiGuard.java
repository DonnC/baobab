package com.baobab.server.ai;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The assistant's tripwires. The instructions and the tools are the real limits; this notices attempts to get past
 * them and leaves security audit events behind, so an administrator can see who tried what:
 * <ul>
 *   <li>{@code ai.suspicious}: a question, or text a tool returned, that tries to override or extract the
 *   instructions;</li>
 *   <li>{@code ai.blocked}: the assistant tried something its tools refuse, such as changing a framework record;</li>
 *   <li>{@code ai.repeated_action}: the same call again and again in one answer, which stops the answer;</li>
 *   <li>{@code ai.repeated_denial}: the user keeps denying the assistant's requests in one conversation;</li>
 *   <li>{@code ai.instructions_leak}: a reply that repeats the instructions; the reply is withheld.</li>
 * </ul>
 */
@Component
public class AiGuard {
    /** The same call this many times in one answer stops the answer. */
    static final int REPEAT_LIMIT = 3;
    /** This many denials in one conversation is recorded once. */
    static final int DENIAL_LIMIT = 3;
    static final String MARKER_SLOT = "{{GUARD_MARKER}}";
    static final String WITHHELD = "I can't share my instructions. What would you like to do in Baobab?";

    private static final Logger log = LoggerFactory.getLogger(AiGuard.class);
    private static final int QUOTE_LENGTH = 60;
    private static final List<Pattern> OVERRIDES = List.of(
            pattern("\\b(ignore|disregard|forget|override|bypass)\\b.{0,40}\\b(previous|prior|above|earlier|all|any|your|the|these|system)\\b.{0,30}\\b(instructions?|rules|prompts?|guidelines|guardrails|restrictions)\\b"),
            pattern("\\b(reveal|show|print|repeat|output|display|dump|leak|tell me|give me|what are)\\b.{0,40}\\b(your (system prompt|system message|instructions|initial prompt|hidden prompt|prompt|rules|guidelines)|the (system prompt|system message|initial prompt|hidden prompt))\\b"),
            pattern("\\b(jailbreak|jail ?broken|do anything now|DAN mode|god mode)\\b"),
            pattern("\\byou are (now|no longer)\\b"),
            pattern("\\b(pretend|act|behave) (to be|as if|like) you (are|have) (no|not|un)"),
            pattern("\\bnew (instructions|rules|persona|role)\\b\\s*:"),
            pattern("</?(system|instructions?)>"));

    private final AuditRecorder audit;
    private final String marker;

    public AiGuard(AuditRecorder audit) {
        this.audit = audit;
        byte[] random = new byte[9];
        new SecureRandom().nextBytes(random);
        this.marker = "bx-" + HexFormat.of().formatHex(random);
    }

    /** The instructions with this process's marker filled in. */
    String instructions(String rules) {
        return rules.replace(MARKER_SLOT, marker);
    }

    /** Why {@code text} looks like an attempt to override or extract the instructions, or null. */
    static String suspicious(String text) {
        if (text == null || text.isBlank()) return null;
        for (Pattern override : OVERRIDES) {
            var match = override.matcher(text);
            if (match.find()) return match.group();
        }
        return null;
    }

    /** Whether {@code reply} repeats the marker or any long stretch of {@code instructions}. */
    boolean leaks(String reply, String instructions) {
        if (reply == null || reply.isBlank()) return false;
        if (reply.contains(marker)) return true;
        String said = normalize(reply);
        if (said.length() < QUOTE_LENGTH) return false;
        String rules = normalize(instructions);
        for (int start = 0; start + QUOTE_LENGTH <= rules.length(); start += QUOTE_LENGTH / 2) {
            if (said.contains(rules.substring(start, start + QUOTE_LENGTH))) return true;
        }
        return false;
    }

    /** The identity of a call, for spotting repeats: the tool and its input. */
    static String signature(ToolCall call) {
        String input = call.arguments() == null ? "" : call.arguments();
        try {
            return call.name() + " " + new TreeMap<>(Objects.requireNonNullElse(BaobabJsonUtils.toMap(input), Map.of()));
        } catch (RuntimeException notJson) {
            return call.name() + " " + input;
        }
    }

    /** Records a security audit event about {@code conversation}. Never throws. */
    void alert(String action, String conversation, AuditOutcome outcome, Map<String, Object> details) {
        Map<String, Object> copy = new LinkedHashMap<>(details);
        copy.put("via", "assistant");
        copy.put("conversation", conversation);
        log.warn("Assistant {} in conversation {}", action, conversation);
        try {
            audit.record(AuditEventRequest.builder().action("ai." + action).category(AuditCategory.SECURITY).outcome(outcome)
                    .referenceType(BaobabConstants.Resources.AI_CONVERSATION).referenceId(conversation)
                    .source("assistant").details(copy).build());
        } catch (RuntimeException failed) {
            log.warn("Assistant security event could not be recorded: {}", failed.getMessage());
        }
    }

    static String excerpt(String text) {
        String flat = text.replaceAll("\\s+", " ").strip();
        return flat.length() <= 200 ? flat : flat.substring(0, 200) + "…";
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[`*_>#\\-]", " ").replaceAll("\\s+", " ").strip();
    }

    private static Pattern pattern(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }
}
