package com.baobab.core.bot;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * How to start a run: what it's about, what it's given, and an optional key. With a key, a start while a run with the
 * same key is unfinished returns that run instead of a new one.
 *
 * <pre>
 * Baobab.bots().start("price-scraper", BotStart.input(Map.of("urls", part)).key("prices:" + today + ":part-3"));
 * Baobab.bots().start("account-creation", BotStart.about(request).key("account:" + request.getName()));
 * </pre>
 */
public record BotStart(@Nullable String referenceType, @Nullable String referenceName, Map<String, Object> input,
                       @Nullable String key, @Nullable String parent, @Nullable String startedBy) {

    public static final int MAX_KEY = 140;

    public BotStart {
        input = input == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(input));
        if ((referenceType == null) != (referenceName == null)) {
            throw new BaobabValidationException("A bot run about a record needs its document type and name.");
        }
        if (key != null && (key.isBlank() || key.length() > MAX_KEY)) {
            throw new BaobabValidationException("A bot run key has 1 to " + MAX_KEY + " characters.");
        }
    }

    public static BotStart none() {
        return new BotStart(null, null, Map.of(), null, null, null);
    }

    public static BotStart about(BaobabDocument record) {
        return none().record(record);
    }

    public static BotStart about(String documentType, String name) {
        return new BotStart(documentType, name, Map.of(), null, null, null);
    }

    public static BotStart input(Map<String, Object> input) {
        return new BotStart(null, null, input, null, null, null);
    }

    public BotStart record(@Nullable BaobabDocument record) {
        if (record == null) return new BotStart(null, null, input, key, parent, startedBy);
        String type = record.getResourceType() != null ? record.getResourceType() : record.getClass().getSimpleName();
        return new BotStart(type, record.getName(), input, key, parent, startedBy);
    }

    public BotStart with(Map<String, Object> values) {
        return new BotStart(referenceType, referenceName, values, key, parent, startedBy);
    }

    public BotStart key(String value) {
        return new BotStart(referenceType, referenceName, input, value, parent, startedBy);
    }

    /** The run that starts this one; set by {@link BotRun#start}. */
    public BotStart childOf(String run) {
        return new BotStart(referenceType, referenceName, input, key, run, startedBy);
    }

    /** What started it, shown on the run ({@code "schedule"}, {@code "hook"}); defaults to the person or code. */
    public BotStart by(String what) {
        return new BotStart(referenceType, referenceName, input, key, parent, what);
    }
}
