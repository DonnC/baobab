package com.baobab.core.presence;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.utils.BaobabJsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Who has a record open right now, and who is changing it, on every server. Reached through {@code Baobab.presence()}.
 * A page says it is still there every {@link #HEARTBEAT} or so; someone not heard from for {@link #KEPT} is gone.
 * When someone arrives, leaves or starts or stops changing the record, the others who have it open are told over
 * WebSocket ({@code /user/queue/presence}, category {@code presence}) with the type and name only, so they ask again.
 *
 * <pre>{@code
 * List<BaobabPresence.Here> others = Baobab.presence().here("Loan", "LN-0042", true);   // I have unsaved changes
 * boolean clash = others.stream().anyMatch(BaobabPresence.Here::editing);
 * }</pre>
 */
@Slf4j
public final class BaobabPresence {
    /** How often a page should say it is still there. */
    public static final Duration HEARTBEAT = Duration.ofSeconds(20);
    /** How long someone counts as there after they were last heard from. */
    public static final Duration KEPT = Duration.ofSeconds(45);
    public static final String DESTINATION = "/queue/presence";
    public static final String CATEGORY = "presence";
    private static final int MAX_SHOWN = 50;

    /** Someone with the record open: their user id, whether they have unsaved changes, and since when. */
    public record Here(String user, boolean editing, Instant since) {}

    record Stored(boolean editing, long since) {}

    private final BaobabSharedStore store;
    private final @Nullable RealtimeService realtime;
    private final Clock clock;

    public BaobabPresence(BaobabSharedStore store, @Nullable RealtimeService realtime) {
        this(store, realtime, Clock.systemUTC());
    }

    public BaobabPresence(BaobabSharedStore store, @Nullable RealtimeService realtime, Clock clock) {
        this.store = store;
        this.realtime = realtime;
        this.clock = clock;
    }

    /**
     * The signed-in person has this record open ({@code editing}: with unsaved changes). Returns the others who have it
     * open, longest first, at most 50. Call it again every {@link #HEARTBEAT}, and when {@code editing} changes.
     */
    public List<Here> here(String documentType, String name, boolean editing) {
        String user = requireUser();
        String key = key(documentType, name);
        Map<String, String> before = store.entries(key);
        Stored previous = read(before.get(user));
        long since = previous == null ? clock.millis() : previous.since();
        store.entryPut(key, user, BaobabJsonUtils.toJson(new Stored(editing, since)), KEPT);
        if (previous == null || previous.editing() != editing) tell(before, user, documentType, name);
        return others(before, user);
    }

    /** The signed-in person closed the record. */
    public void leave(String documentType, String name) {
        String user = requireUser();
        String key = key(documentType, name);
        if (store.entryDelete(key, user)) tell(store.entries(key), user, documentType, name);
    }

    /** Everyone who has the record open, longest first, at most 50. */
    public List<Here> who(String documentType, String name) {
        return others(store.entries(key(documentType, name)), null);
    }

    private List<Here> others(Map<String, String> entries, @Nullable String me) {
        List<Here> found = new ArrayList<>();
        entries.forEach((user, value) -> {
            Stored stored = read(value);
            if (stored != null && !user.equals(me)) found.add(new Here(user, stored.editing(), Instant.ofEpochMilli(stored.since())));
        });
        found.sort(Comparator.comparing(Here::since).thenComparing(Here::user));
        return found.size() > MAX_SHOWN ? List.copyOf(found.subList(0, MAX_SHOWN)) : List.copyOf(found);
    }

    private void tell(Map<String, String> entries, String me, String documentType, String name) {
        if (realtime == null) return;
        for (String user : entries.keySet()) {
            if (user.equals(me)) continue;
            try {
                realtime.publish(RealtimeDispatchRequest.builder().userId(user).destination(DESTINATION).category(CATEGORY)
                        .payload(Map.of("document_type", documentType, "name", name)).build());
            } catch (RuntimeException failure) {
                log.warn("Presence change not sent; failureType={}", failure.getClass().getSimpleName());
            }
        }
    }

    private static @Nullable Stored read(@Nullable String value) {
        if (value == null) return null;
        try {
            return BaobabJsonUtils.fromJson(value, Stored.class);
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    private static String key(String documentType, String name) {
        if (documentType == null || documentType.isBlank() || name == null || name.isBlank()) {
            throw new BaobabValidationException("Name the document type and the record.");
        }
        String scope = TenantContext.current().map(execution -> execution.tenantId()).orElse(SharedKeys.SITE);
        return SharedKeys.of(scope == null ? SharedKeys.SITE : scope, "presence", "record", documentType + "/" + name);
    }

    private static String requireUser() {
        return TenantContext.current().map(execution -> execution.userId()).filter(user -> user != null && !user.isBlank())
                .orElseThrow(() -> new BaobabValidationException("Presence needs a signed-in person."));
    }
}
