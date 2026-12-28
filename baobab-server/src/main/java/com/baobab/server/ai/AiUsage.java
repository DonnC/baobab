package com.baobab.server.ai;

import com.baobab.core.document.AiMessage;
import com.baobab.core.exception.BaobabAiException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.*;
import java.util.*;

/**
 * Token use per user per day and per workspace per month, for the limits in AI Settings, kept in one table every
 * server shares ({@value #TABLE}); days and months are UTC.
 *
 * <p>Each model step {@linkplain #reserve reserves} its likely size before it is sent, in one conditional update per
 * counter, so requests running at once on any server see each other: once a counter reaches its limit, no new step
 * starts. When the step answers, {@linkplain #add the difference} between what it used and what it reserved is
 * settled. A limit can therefore be passed by at most what the steps already running use, never by any number of
 * requests that all read the same remaining allowance. A counter starts from the stored messages the first time its
 * day or month is used.
 */
@Slf4j
@Component
public class AiUsage {
    static final String TABLE = "baobab_ai_usage";
    private final AiMessageService messages;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private volatile boolean tableReady;

    @org.springframework.beans.factory.annotation.Autowired
    public AiUsage(AiMessageService messages, JdbcTemplate jdbc) {
        this(messages, jdbc, Clock.systemUTC());
    }

    AiUsage(AiMessageService messages, JdbcTemplate jdbc, Clock clock) {
        this.messages = messages;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Throws {@link BaobabAiException.Reason#LIMIT_REACHED} when either limit is used up. Reserves nothing. */
    public void check(AiConfig config, String workspace, String user) {
        reserve(config, workspace, user, 0);
    }

    /**
     * Admits a model step of about {@code tokens}, adding them to both counters at once, or throws
     * {@link BaobabAiException.Reason#LIMIT_REACHED} when either is used up (and adds nothing).
     */
    public void reserve(AiConfig config, String workspace, String user, long tokens) {
        String userKey = userKey(user);
        String workspaceKey = WORKSPACE;
        if (!take(workspace, userKey, today(), config.userDailyTokens(), tokens)) {
            throw new BaobabAiException(BaobabAiException.Reason.LIMIT_REACHED,
                    "You have used today's assistant allowance. It resets at midnight UTC.");
        }
        if (!take(workspace, workspaceKey, month(), config.tenantMonthlyTokens(), tokens)) {
            give(workspace, userKey, today(), -tokens);
            throw new BaobabAiException(BaobabAiException.Reason.LIMIT_REACHED,
                    "This workspace has used this month's assistant allowance. An administrator can raise it in AI Settings.");
        }
    }

    /** Adds {@code tokens} to both counters; negative after a step used less than it reserved. */
    public void add(String workspace, String user, long tokens) {
        if (tokens == 0) return;
        give(workspace, userKey(user), today(), tokens);
        give(workspace, WORKSPACE, month(), tokens);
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

    public long userToday(String workspace, String user) { return read(workspace, userKey(user), today()); }

    public long workspaceThisMonth(String workspace) { return read(workspace, WORKSPACE, month()); }

    /** Tokens per user this month, for administrators. */
    public Map<String, Long> byUserThisMonth(String workspace) {
        Map<String, Long> totals = new TreeMap<>();
        stored(workspace, monthStart(), null, page -> {
            for (AiMessage message : page) totals.merge(Objects.toString(message.getOwner(), ""), tokens(message), Long::sum);
        });
        return totals;
    }

    // ---- The shared counters ----

    private static final String WORKSPACE = "workspace";

    private static String userKey(String user) { return "user:" + user; }

    private String today() { return LocalDate.now(clock).toString(); }

    private String month() { return YearMonth.now(clock).toString(); }

    /** Adds {@code tokens} when the counter is below {@code limit} (no limit when 0 or less); false when it is not. */
    private boolean take(String workspace, String key, String period, long limit, long tokens) {
        ensure(workspace, key, period);
        if (limit <= 0) {
            if (tokens != 0) give(workspace, key, period, tokens);
            return true;
        }
        return jdbc.update("UPDATE " + TABLE + " SET tokens = tokens + ? WHERE tenant_id = ? AND counter = ? AND period = ? AND tokens < ?",
                tokens, workspace, key, period, limit) == 1;
    }

    private void give(String workspace, String key, String period, long tokens) {
        ensure(workspace, key, period);
        jdbc.update("UPDATE " + TABLE + " SET tokens = tokens + ? WHERE tenant_id = ? AND counter = ? AND period = ?",
                tokens, workspace, key, period);
    }

    private long read(String workspace, String key, String period) {
        ensure(workspace, key, period);
        Long tokens = jdbc.queryForObject("SELECT tokens FROM " + TABLE + " WHERE tenant_id = ? AND counter = ? AND period = ?",
                Long.class, workspace, key, period);
        return tokens == null ? 0 : tokens;
    }

    /** The counter's row, made the first time its day or month is used, from the messages stored so far. */
    private void ensure(String workspace, String key, String period) {
        ensureTable();
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE + " WHERE tenant_id = ? AND counter = ? AND period = ?",
                Integer.class, workspace, key, period);
        if (rows != null && rows > 0) return;
        boolean daily = !WORKSPACE.equals(key);
        Instant since = daily ? LocalDate.parse(period).atStartOfDay().toInstant(ZoneOffset.UTC) : monthStart();
        long start = sum(workspace, since, daily ? key.substring("user:".length()) : null);
        try {
            jdbc.update("INSERT INTO " + TABLE + " (tenant_id, counter, period, tokens) VALUES (?, ?, ?, ?)", workspace, key, period, start);
        } catch (org.springframework.dao.DuplicateKeyException raced) {
            // Another request or server made it at the same moment, from the same messages.
        }
    }

    private void ensureTable() {
        if (tableReady) return;
        synchronized (this) {
            if (tableReady) return;
            jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + " (tenant_id VARCHAR(64) NOT NULL, counter VARCHAR(400) NOT NULL,"
                    + " period VARCHAR(10) NOT NULL, tokens BIGINT NOT NULL, PRIMARY KEY (tenant_id, counter, period))");
            tableReady = true;
        }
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
