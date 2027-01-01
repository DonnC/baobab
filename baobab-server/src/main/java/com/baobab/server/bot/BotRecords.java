package com.baobab.server.bot;

import com.baobab.core.bot.BotRunState;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Reads and writes Bot, Bot Run and Bot Run Step records through the ordinary document service. Callers choose the
 * user: the engine writes as the workspace's system user, REST reads as the caller.
 */
@Component
class BotRecords {
    static final String BOT = "Bot";
    static final String RUN = "BotRun";
    static final String STEP = "BotRunStep";
    /** Steps read per query when a visit loads a run's finished steps. */
    static final int STEP_PAGE = 500;

    private static final List<String> UNFINISHED = BotRunState.UNFINISHED.stream().map(BotRunState::label).toList();

    private static final int SAVE_ATTEMPTS = 5;

    private final GenericDocumentService documents;
    private final Map<String, String> botNames = new ConcurrentHashMap<>();

    BotRecords(GenericDocumentService documents) {
        this.documents = documents;
    }

    // ---------------------------------------------------------------- bots

    Optional<BaobabDocument> bot(String name) {
        return documents.getDocument(BOT, name);
    }

    /** The name of the bot a run belongs to: its Bot link holds the Bot record's id. */
    String botName(BaobabDocument run) {
        String linked = text(run, "bot");
        if (linked.isBlank()) return linked;
        return botNames.computeIfAbsent(linked, id -> documents.getDocument(BOT, id).map(BaobabDocument::getName).orElse(id));
    }

    /** The id a link to run {@code name} holds, for filters on link fields. */
    String runId(String name) {
        return run(name).map(found -> String.valueOf(found.getId())).orElse(name);
    }

    /** The run name behind a link to a run, which holds the run's id. */
    @Nullable String runName(BaobabDocument record, String field) {
        String linked = text(record, field);
        if (linked.isBlank()) return null;
        return documents.getDocument(RUN, linked).map(BaobabDocument::getName).orElse(linked);
    }

    /** The id a run's Bot link holds for a bot name, for filters. */
    String botId(String name) {
        return bot(name).map(found -> String.valueOf(found.getId())).orElse(name);
    }

    BaobabDocument saveBot(BaobabDocument bot) {
        return documents.save(bot);
    }

    BaobabDocument newBot(Map<String, Object> values) {
        return insert(BOT, values);
    }

    void updateBot(String name, Map<String, Object> values) {
        BaobabDocument bot = fresh(BOT, name).orElseThrow();
        documents.save(documents.applyInput(BOT, bot, values));
    }

    // ---------------------------------------------------------------- runs

    BaobabDocument newRun(Map<String, Object> values) {
        return insert(RUN, values);
    }

    /** The run as stored now, past any cached copy. */
    Optional<BaobabDocument> run(String id) {
        return fresh(RUN, id);
    }

    /** Saves these values onto the run as stored now; a save that lands in between is reloaded and kept. */
    BaobabDocument updateRun(String id, Map<String, Object> values) {
        for (int attempt = 1; ; attempt++) {
            BaobabDocument run = fresh(RUN, id).orElseThrow();
            try {
                return documents.save(documents.applyInput(RUN, run, values));
            } catch (BaobabConflictException changed) {
                if (attempt == SAVE_ATTEMPTS) throw changed;
            }
        }
    }

    Optional<BaobabDocument> unfinishedWithKey(String bot, String key) {
        return documents.getList(RUN, List.of(eq("bot", botId(bot)), eq("run_key", key),
                new FilterCriterion("state", SqlFilterOperator.IN, UNFINISHED)), 1, 0).stream().findFirst();
    }

    boolean anyUnfinished(String bot) {
        return !documents.getList(RUN, List.of(eq("bot", botId(bot)), new FilterCriterion("state", SqlFilterOperator.IN, UNFINISHED)), 1, 0).isEmpty();
    }

    /**
     * Runs whose next look is due, oldest first: queued or waiting runs whose try is due, and running runs whose
     * visit was lost (a server stopped mid-visit), which a visit marks to be looked at again.
     */
    List<BaobabDocument> due(Instant now, int limit) {
        return documents.getList(RUN, List.of(new FilterCriterion("state", SqlFilterOperator.IN,
                        List.of(BotRunState.QUEUED.label(), BotRunState.WAITING.label(), BotRunState.RUNNING.label())),
                new FilterCriterion("wake_at", SqlFilterOperator.LTE, now)), ListOrder.ascending("wake_at"), limit, 0);
    }

    /** The runs a run started, oldest first, one page. */
    List<BaobabDocument> children(String parent, int limit, int offset) {
        return documents.getList(RUN, List.of(eq("parent_run", runId(parent))), ListOrder.ascending(BaobabConstants.FIELD_CREATED_AT), limit, offset);
    }

    /** Runs waiting on any of {@code reasons} in {@code waiting_for}, such as the runs waiting for one child. */
    List<BaobabDocument> waitingFor(String waitingFor, int limit) {
        return documents.getList(RUN, List.of(eq("state", BotRunState.WAITING.label()), eq("waiting_for", waitingFor)), limit, 0);
    }

    /** Queued or waiting runs that wait for {@code waitingFor}, such as a paused bot. */
    List<BaobabDocument> waitingForAny(String waitingFor, int limit) {
        return documents.getList(RUN, List.of(new FilterCriterion("state", SqlFilterOperator.IN, List.of(BotRunState.QUEUED.label(), BotRunState.WAITING.label())),
                eq("waiting_for", waitingFor)), limit, 0);
    }

    /** Recent runs of a bot, newest first, to count failures in a row. */
    List<BaobabDocument> latest(String bot, int limit) {
        return documents.getList(RUN, List.of(eq("bot", botId(bot))), ListOrder.descending("started_at"), limit, 0);
    }

    // ---------------------------------------------------------------- steps

    /** Every step of a run in order, read a page at a time. */
    List<BaobabDocument> steps(String run) {
        List<BaobabDocument> all = new ArrayList<>();
        for (int offset = 0; ; offset += STEP_PAGE) {
            List<BaobabDocument> page = documents.getList(STEP, List.of(eq("run", runId(run))), ListOrder.ascending("seq"), STEP_PAGE, offset);
            all.addAll(page);
            if (page.size() < STEP_PAGE) return all;
        }
    }

    BaobabDocument newStep(Map<String, Object> values) {
        return insert(STEP, values);
    }

    BaobabDocument updateStep(BaobabDocument step, Map<String, Object> values) {
        return documents.save(documents.applyInput(STEP, step, values));
    }

    // ---------------------------------------------------------------- helpers

    private BaobabDocument insert(String type, Map<String, Object> values) {
        GenericDocument document = new GenericDocument();
        document.setResourceType(type);
        return documents.insert(type, documents.applyInput(type, document, values));
    }

    private Optional<BaobabDocument> fresh(String type, String name) {
        documents.forgetCached(type, name);
        return documents.getDocument(type, name);
    }

    /** A JSON field of a record as a map; empty when blank. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> map(BaobabDocument document, String field) {
        Object value = document.fieldValue(field);
        if (value == null) return new LinkedHashMap<>();
        if (value instanceof Map<?, ?> values) return new LinkedHashMap<>((Map<String, Object>) values);
        String text = value.toString();
        return text.isBlank() ? new LinkedHashMap<>() : new LinkedHashMap<>(BaobabJsonUtils.fromJson(text, Map.class));
    }

    /** JSON text for a JSON field, refused past {@code max} characters. */
    static String json(Object value, int max, String what) {
        String text = BaobabJsonUtils.toJson(value);
        if (text.length() > max) {
            throw new BaobabValidationException(what + " is " + text.length() + " characters; at most " + max + ". Keep large data in files.");
        }
        return text;
    }

    static String text(BaobabDocument document, String field) {
        Object value = document.fieldValue(field);
        return value == null ? "" : value.toString();
    }

    static int number(BaobabDocument document, String field, int fallback) {
        Object value = document.fieldValue(field);
        if (value instanceof Number number) return number.intValue();
        if (value == null || value.toString().isBlank()) return fallback;
        try {
            return Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException notANumber) {
            return fallback;
        }
    }

    private static FilterCriterion eq(String field, Object value) {
        return new FilterCriterion(field, SqlFilterOperator.EQ, value);
    }
}
