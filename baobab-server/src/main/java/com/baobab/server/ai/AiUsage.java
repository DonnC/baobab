package com.baobab.server.ai;

import com.baobab.core.document.AiMessage;
import com.baobab.core.exception.BaobabAiException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Token use per user per day and per workspace per month, for the limits in AI Settings. Counters start from the
 * stored messages the first time they are needed and are kept up to date in memory; days and months are UTC.
 */
@Component
public class AiUsage {
    private final AiMessageService messages;
    private final Clock clock;
    private final Map<String, AtomicLong> counters = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public AiUsage(AiMessageService messages) {
        this(messages, Clock.systemUTC());
    }

    AiUsage(AiMessageService messages, Clock clock) {
        this.messages = messages;
        this.clock = clock;
    }

    /** Throws {@link BaobabAiException.Reason#LIMIT_REACHED} when either limit is used up. */
    public void check(AiConfig config, String workspace, String user) {
        if (config.userDailyTokens() > 0 && userToday(workspace, user) >= config.userDailyTokens()) {
            throw new BaobabAiException(BaobabAiException.Reason.LIMIT_REACHED,
                    "You have used today's assistant allowance. It resets at midnight UTC.");
        }
        if (config.tenantMonthlyTokens() > 0 && workspaceThisMonth(workspace) >= config.tenantMonthlyTokens()) {
            throw new BaobabAiException(BaobabAiException.Reason.LIMIT_REACHED,
                    "This workspace has used this month's assistant allowance. An administrator can raise it in AI Settings.");
        }
    }

    public void add(String workspace, String user, long tokens) {
        if (tokens <= 0) return;
        userCounter(workspace, user).addAndGet(tokens);
        workspaceCounter(workspace).addAndGet(tokens);
    }

    /** Counts an answer that belongs to no conversation, and stores it so the count survives a restart. */
    public void record(String workspace, String user, Usage used) {
        if (used == null || used.getTotalTokens() == 0) return;
        AiMessage message = new AiMessage();
        message.setRole("assistant");
        message.setStatus("done");
        message.setInputTokens(used.getPromptTokens());
        message.setOutputTokens(used.getCompletionTokens());
        message.setOwner(user);
        AiTranscript.write(message, AiTranscript.empty());
        add(workspace, user, used.getTotalTokens());
        messages.insert(BaobabConstants.Resources.AI_MESSAGE, message);
    }

    public long userToday(String workspace, String user) { return userCounter(workspace, user).get(); }

    public long workspaceThisMonth(String workspace) { return workspaceCounter(workspace).get(); }

    /** Tokens per user this month, for administrators. */
    public Map<String, Long> byUserThisMonth(String workspace) {
        Map<String, Long> totals = new TreeMap<>();
        stored(workspace, monthStart(), null, page -> {
            for (AiMessage message : page) totals.merge(Objects.toString(message.getOwner(), ""), tokens(message), Long::sum);
        });
        return totals;
    }

    private AtomicLong userCounter(String workspace, String user) {
        LocalDate today = LocalDate.now(clock);
        return counters.computeIfAbsent("u|" + workspace + "|" + user + "|" + today,
                key -> new AtomicLong(sum(workspace, today.atStartOfDay().toInstant(ZoneOffset.UTC), user)));
    }

    private AtomicLong workspaceCounter(String workspace) {
        YearMonth month = YearMonth.now(clock);
        return counters.computeIfAbsent("w|" + workspace + "|" + month,
                key -> new AtomicLong(sum(workspace, monthStart(), null)));
    }

    private Instant monthStart() { return YearMonth.now(clock).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC); }

    /** Every assistant message since {@code since}, a page at a time: a busy month holds far more than one page. */
    private void stored(String workspace, Instant since, String owner, java.util.function.Consumer<List<AiMessage>> work) {
        List<FilterCriterion> filters = new ArrayList<>();
        filters.add(new FilterCriterion("created_at", SqlFilterOperator.GTE, since));
        if (owner != null) filters.add(new FilterCriterion("owner", SqlFilterOperator.EQ, owner));
        filters.add(new FilterCriterion("role", SqlFilterOperator.EQ, "assistant"));
        TenantContext.callAs(TenantContext.system(workspace), () -> com.baobab.core.persistence.BaobabPages.each((paged, order, size) ->
                messages.getList(BaobabConstants.Resources.AI_MESSAGE, paged, order, size, 0), filters, com.baobab.core.persistence.BaobabPages.defaultSize(), work));
    }

    private long sum(String workspace, Instant since, String owner) {
        long[] total = {0};
        stored(workspace, since, owner, page -> total[0] += page.stream().mapToLong(AiUsage::tokens).sum());
        return total[0];
    }

    private static long tokens(AiMessage message) {
        return (message.getInputTokens() == null ? 0 : message.getInputTokens()) + (message.getOutputTokens() == null ? 0 : message.getOutputTokens());
    }
}
