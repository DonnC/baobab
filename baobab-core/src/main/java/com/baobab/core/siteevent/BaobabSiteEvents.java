package com.baobab.core.siteevent;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.core.utils.CommittedEffects;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Messages every server of the site receives at once (Redis publish and subscribe): "this changed, drop what you
 * hold". Send ids, never the changed data, and never anything a person may not see.
 *
 * <pre>{@code
 * Baobab.siteEvents().publish("billing.rates-changed", Map.of("pair", "USD-ZWG"));
 *
 * // Anywhere, on every server:
 * Baobab.siteEvents().subscribe("billing.rates-changed", event -> localRates.remove(event.text("pair")));
 * // or on a bean method: @BaobabOnSiteEvent("billing.rates-changed")
 * }</pre>
 *
 * <p>A server that is disconnected when an event is sent misses it: use site events to keep copies fresh, with an
 * expiry as the safety net, and background jobs or the database for work that must happen.
 */
public class BaobabSiteEvents {

    private static final Logger log = LoggerFactory.getLogger(BaobabSiteEvents.class);
    /** Largest message, in characters of JSON: ids and names, not records. */
    public static final int MAX_MESSAGE = 16_384;

    private final SiteEventTransport transport;
    private final String server = UUID.randomUUID().toString();
    private final Map<String, List<Consumer<SiteEvent>>> handlers = new ConcurrentHashMap<>();

    public BaobabSiteEvents(SiteEventTransport transport) {
        this.transport = transport;
        transport.receive(this::arrived);
    }

    /** Sends {@code data} under {@code topic} from the current workspace (or for the site, outside one). */
    public void publish(String topic, Map<String, ?> data) {
        String workspace = TenantContext.current().map(execution -> execution.tenantId()).orElse(null);
        send(topic, workspace, data);
    }

    /**
     * Sends {@code data} under {@code topic} once the current transaction commits (at once outside one), and not at all
     * when it rolls back: the usual way to say "this changed" after a save. The workspace is the one current now. A
     * failure to send is logged, not thrown, since the change itself is already saved; keep an expiry on what the
     * event refreshes so a missed one is caught up.
     * <pre>{@code
     * Baobab.siteEvents().publishAfterCommit("billing.rates-changed", Map.of("pair", pair));
     * }</pre>
     */
    public void publishAfterCommit(String topic, Map<String, ?> data) {
        String checked = SharedKeys.checked(topic, "topic");
        String workspace = TenantContext.current().map(execution -> execution.tenantId()).orElse(null);
        Map<String, ?> copy = data == null ? Map.of() : new LinkedHashMap<>(data);
        CommittedEffects.run(() -> {
            try {
                send(checked, workspace, copy);
            } catch (RuntimeException failure) {
                log.warn("Site event {} not sent: {}", checked, failure.toString());
            }
        });
    }

    /** Sends {@code data} under {@code topic} for the whole site, whatever the current workspace. */
    public void publishSiteWide(String topic, Map<String, ?> data) {
        send(topic, null, data);
    }

    /** Calls {@code handler} for every event under {@code topic}; close the result to stop. */
    public AutoCloseable subscribe(String topic, Consumer<SiteEvent> handler) {
        List<Consumer<SiteEvent>> list = handlers.computeIfAbsent(SharedKeys.checked(topic, "topic"), t -> new CopyOnWriteArrayList<>());
        list.add(handler);
        return () -> list.remove(handler);
    }

    /** True when other servers receive these events (Redis). */
    public boolean sharedBetweenServers() {
        return transport.sharedBetweenServers();
    }

    private void send(String topic, @Nullable String workspace, Map<String, ?> data) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("topic", SharedKeys.checked(topic, "topic"));
        message.put("workspace", workspace);
        message.put("server", server);
        message.put("at", Instant.now().toString());
        message.put("data", data == null ? Map.of() : data);
        String json = BaobabJsonUtils.toJson(message);
        if (json.length() > MAX_MESSAGE) {
            throw new BaobabValidationException("A site event may hold at most " + MAX_MESSAGE
                    + " characters; send ids and let each server read what it needs.");
        }
        transport.send(json);
    }

    @SuppressWarnings("unchecked")
    private void arrived(String json) {
        Map<String, Object> message;
        try {
            message = BaobabJsonUtils.tryFromJson(json, Map.class).orElse(null);
        } catch (RuntimeException unreadable) {
            message = null;
        }
        if (message == null || !(message.get("topic") instanceof String topic)) return;
        List<Consumer<SiteEvent>> list = handlers.get(topic);
        if (list == null || list.isEmpty()) return;
        String workspace = message.get("workspace") instanceof String w ? w : null;
        Map<String, Object> data = message.get("data") instanceof Map<?, ?> d ? (Map<String, Object>) d : Map.of();
        Instant at = message.get("at") instanceof String text ? Instant.parse(text) : Instant.now();
        SiteEvent event = new SiteEvent(topic, workspace, Map.copyOf(withoutNulls(data)), server.equals(message.get("server")), at);
        for (Consumer<SiteEvent> handler : list) {
            Thread.ofVirtual().name("baobab-site-event-" + topic).start(() -> deliver(handler, event));
        }
    }

    private static void deliver(Consumer<SiteEvent> handler, SiteEvent event) {
        try {
            if (event.workspace() == null) handler.accept(event);
            else TenantContext.runAs(TenantContext.system(event.workspace()), () -> handler.accept(event));
        } catch (RuntimeException failed) {
            log.warn("A handler of site event {} failed: {}", event.topic(), failed.toString());
        }
    }

    private static Map<String, Object> withoutNulls(Map<String, Object> data) {
        Map<String, Object> copy = new LinkedHashMap<>();
        data.forEach((key, value) -> {
            if (key != null && value != null) copy.put(key, value);
        });
        return copy;
    }
}
