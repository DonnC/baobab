package com.baobab.core.stream;

import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.shared.StreamEntry;
import com.baobab.core.utils.BaobabJsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Streams of events every server shares (Redis streams), kept in order and read back at will. Unlike site events,
 * nothing is lost when no server is listening: each group gets every event once, shared among its servers, and an
 * event whose handler fails is tried again. Reached through {@code Baobab.streams()}; {@link BaobabOnStream} handles
 * a stream from a bean method.
 *
 * <pre>{@code
 * Baobab.streams().named("billing.payments").add(Map.of("account", "A-1", "cents", 1250));
 * Baobab.streams().named("billing.payments").read(null, 100);           // history, oldest first
 * Baobab.streams().handle("billing.payments", "ledger", event -> post(event));
 * }</pre>
 */
@Slf4j
public final class BaobabStreams implements AutoCloseable {
    static final String DEAD = ".dead";
    static final int TRIES = 5;
    static final Duration RETRY_AFTER = Duration.ofMinutes(1);
    private static final long DEFAULT_KEEP = 100_000;
    private static final int BATCH = 100;
    private static final long IDLE_MAX_MILLIS = 1_000;
    private static final long CLAIM_EVERY_MILLIS = 15_000;

    private final BaobabSharedStore store;
    private final String consumer = "server-" + UUID.randomUUID();
    private final List<Thread> loops = new CopyOnWriteArrayList<>();
    private volatile boolean running = true;
    private final Duration retryAfter;

    public BaobabStreams(BaobabSharedStore store) {
        this(store, RETRY_AFTER);
    }

    /** With a shorter wait before a failed event is tried again; for tests. */
    public BaobabStreams(BaobabSharedStore store, Duration retryAfter) {
        this.store = store;
        this.retryAfter = retryAfter;
    }

    /** The stream with this name (letters, digits, {@code . _ -}). */
    public BaobabStream named(String name) {
        return new BaobabStream(store, SharedKeys.checked(name, "stream name"), DEFAULT_KEEP);
    }

    /**
     * Runs {@code handler} for each event added to {@code stream} from now on, once for {@code group} across the
     * site, on a virtual thread of its own, as the framework in the event's workspace. Usually declared with
     * {@link BaobabOnStream} instead.
     */
    public void handle(String stream, String group, Consumer<StreamEvent> handler) {
        String name = SharedKeys.checked(stream, "stream name");
        String groupName = SharedKeys.checked(group, "stream group");
        Thread loop = Thread.ofVirtual().name("baobab-stream-" + name + "-" + groupName).start(() -> run(name, groupName, handler));
        loops.add(loop);
    }

    private void run(String stream, String group, Consumer<StreamEvent> handler) {
        String key = key(stream);
        long idle = 50;
        long claimedAt = System.currentTimeMillis();
        while (running) {
            try {
                List<StreamEntry> entries = store.streamRead(key, group, consumer, BATCH);
                if (entries.isEmpty() && System.currentTimeMillis() - claimedAt >= Math.min(CLAIM_EVERY_MILLIS, retryAfter.toMillis())) {
                    claimedAt = System.currentTimeMillis();
                    entries = store.streamClaim(key, group, consumer, retryAfter, BATCH);
                }
                if (entries.isEmpty()) {
                    Thread.sleep(idle);
                    idle = Math.min(IDLE_MAX_MILLIS, idle * 2);
                    continue;
                }
                idle = 50;
                List<String> done = new ArrayList<>();
                for (StreamEntry entry : entries) {
                    if (deliver(stream, group, entry, handler)) done.add(entry.id());
                }
                store.streamAck(key, group, done);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException unavailable) {
                // Redis away for a moment: wait, then carry on where the group left off.
                log.warn("Stream {} not read; failureType={}", stream, unavailable.getClass().getSimpleName());
                try {
                    Thread.sleep(IDLE_MAX_MILLIS);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** True when the entry is finished with: handled, unreadable, or moved to the dead stream. */
    private boolean deliver(String stream, String group, StreamEntry entry, Consumer<StreamEvent> handler) {
        StreamEvent event = event(stream, entry);
        if (event == null) return true;
        try {
            TenantContext.runAs(TenantContext.system(event.workspace()), () -> handler.accept(event));
            return true;
        } catch (RuntimeException failure) {
            String tries = SharedKeys.of(SharedKeys.SITE, "stream-tries", stream, group + "/" + entry.id());
            long tried = store.increment(tries, 1, Duration.ofDays(1));
            if (tried < TRIES) {
                log.warn("Stream {} event {} failed for {} (try {} of {}); failureType={}", stream, entry.id(), group, tried, TRIES,
                        failure.getClass().getSimpleName());
                return false;
            }
            Map<String, Object> dead = new LinkedHashMap<>();
            dead.put("w", event.workspace());
            dead.put("at", System.currentTimeMillis());
            dead.put("d", Map.of("stream", stream, "group", group, "id", entry.id(), "data", event.data(),
                    "failure", failure.getClass().getSimpleName()));
            store.streamAdd(key(stream + DEAD), BaobabJsonUtils.toJson(dead), DEFAULT_KEEP);
            store.delete(tries);
            log.error("Stream {} event {} moved to {} after {} tries for {}", stream, entry.id(), stream + DEAD, TRIES, group);
            return true;
        }
    }

    static String key(String stream) {
        return SharedKeys.of(SharedKeys.SITE, "stream", stream, "events");
    }

    @SuppressWarnings("unchecked")
    static @Nullable StreamEvent event(String stream, StreamEntry entry) {
        try {
            Map<String, Object> stored = BaobabJsonUtils.fromJson(entry.value(), Map.class);
            Object data = stored.get("d");
            Object workspace = stored.get("w");
            return new StreamEvent(entry.id(), stream, workspace == null ? null : workspace.toString(),
                    data instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of(), BaobabStream.at(stored.get("at")));
        } catch (RuntimeException unreadable) {
            log.warn("Stream {} entry {} is not readable and was skipped", stream, entry.id());
            return null;
        }
    }

    /** Stops the handlers; the events they had not finished go to another server after a minute. */
    @Override
    public void close() {
        running = false;
        loops.forEach(Thread::interrupt);
    }
}
