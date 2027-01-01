package com.baobab.core.stream;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.StreamEntry;
import com.baobab.core.utils.BaobabJsonUtils;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One named stream: add events, and read them back in order. Made by {@code Baobab.streams().named(name)}. */
public final class BaobabStream {
    static final int MAX_EVENT_CHARS = 64 * 1024;
    private static final int MAX_PAGE = 1_000;

    /** Events read back, and the id to pass as {@code after} for the next page (null when there are no more yet). */
    public record Page(List<StreamEvent> events, @Nullable String next) {}

    private final BaobabSharedStore store;
    private final String name;
    private final long keep;

    BaobabStream(BaobabSharedStore store, String name, long keep) {
        this.store = store;
        this.name = name;
        this.keep = keep;
    }

    /** The same stream, keeping about its newest {@code events} (100,000 by default). */
    public BaobabStream keepingAbout(long events) {
        if (events < 1) throw new BaobabValidationException("A stream keeps at least one event.");
        return new BaobabStream(store, name, events);
    }

    /** Adds an event in the current workspace and returns its id. Its data is kept as JSON, at most 64 KB. */
    public String add(Map<String, ?> data) {
        Map<String, Object> stored = new LinkedHashMap<>();
        stored.put("w", TenantContext.current().map(execution -> execution.tenantId()).orElse(null));
        stored.put("at", System.currentTimeMillis());
        stored.put("d", data);
        String json = BaobabJsonUtils.toJson(stored);
        if (json.length() > MAX_EVENT_CHARS) throw new BaobabValidationException("A stream event is at most 64 KB; keep large data in a record and add its name.");
        return store.streamAdd(BaobabStreams.key(name), json, keep);
    }

    /**
     * The current workspace's events after {@code after} (from the oldest kept when null), oldest first, at most
     * {@code count} (up to 1,000) looked at. Use it to replay history or catch up.
     */
    public Page read(@Nullable String after, int count) {
        int size = Math.max(1, Math.min(MAX_PAGE, count));
        List<StreamEntry> entries = store.streamRange(BaobabStreams.key(name), after, size);
        String workspace = TenantContext.current().map(execution -> execution.tenantId()).orElse(null);
        List<StreamEvent> events = new ArrayList<>();
        for (StreamEntry entry : entries) {
            StreamEvent event = BaobabStreams.event(name, entry);
            if (event != null && (workspace == null || workspace.equals(event.workspace()))) events.add(event);
        }
        return new Page(events, entries.size() < size ? null : entries.getLast().id());
    }

    public String name() {
        return name;
    }

    static Instant at(Object millis) {
        return millis instanceof Number number ? Instant.ofEpochMilli(number.longValue()) : Instant.EPOCH;
    }
}
