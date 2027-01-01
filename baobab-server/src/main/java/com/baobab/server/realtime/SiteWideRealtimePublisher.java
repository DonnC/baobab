package com.baobab.server.realtime;

import com.baobab.core.realtime.RealtimeMessage;
import com.baobab.core.realtime.RealtimePublisher;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.SiteEvent;
import com.baobab.core.utils.BaobabJsonUtils;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live hints reach people connected to any server: each hint goes to this server's WebSocket clients and, through a
 * site event, to every other server's. Delivery checks (who may read which document type) run on the server that
 * delivers, as before.
 */
public final class SiteWideRealtimePublisher implements RealtimePublisher {

    static final String TOPIC = "baobab.realtime";
    private static final Logger log = LoggerFactory.getLogger(SiteWideRealtimePublisher.class);

    private final RealtimePublisher local;
    private final BaobabSiteEvents events;

    public SiteWideRealtimePublisher(RealtimePublisher local, BaobabSiteEvents events) {
        this.local = local;
        this.events = events;
        events.subscribe(TOPIC, this::fromAnotherServer);
    }

    @Override
    public void publishToUser(String userId, String destination, RealtimeMessage message) {
        local.publishToUser(userId, destination, message);
        relay("user", userId, destination, message);
    }

    @Override
    public void publishToTenant(String tenantId, String destination, RealtimeMessage message) {
        local.publishToTenant(tenantId, destination, message);
        relay("tenant", tenantId, destination, message);
    }

    private void relay(String to, String target, String destination, RealtimeMessage message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("to", to);
        data.put("target", target);
        data.put("destination", destination);
        data.put("message", BaobabJsonUtils.convert(message, Map.class));
        try {
            events.publishSiteWide(TOPIC, data);
        } catch (RuntimeException tooLargeOrDown) {
            // The hint still reached this server's clients; the others refresh on their next read.
            log.warn("A live hint for {} reached this server only: {}", destination, tooLargeOrDown.getMessage());
        }
    }

    private void fromAnotherServer(SiteEvent event) {
        if (event.fromHere() || !(event.data().get("message") instanceof Map<?, ?> body)) return;
        RealtimeMessage message = BaobabJsonUtils.convert(body, RealtimeMessage.class);
        String target = event.text("target");
        String destination = event.text("destination");
        if (target == null || destination == null) return;
        if ("user".equals(event.text("to"))) local.publishToUser(target, destination, message);
        else local.publishToTenant(target, destination, message);
    }
}
