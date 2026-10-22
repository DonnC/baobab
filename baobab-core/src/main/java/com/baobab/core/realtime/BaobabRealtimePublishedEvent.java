package com.baobab.core.realtime;

/**
 * Local in-process event emitted after Baobab publishes a realtime message.
 *
 * <p>Developers can observe this event with Spring's {@code @EventListener}
 * when they need side effects driven by realtime publication without coupling
 * directly to the websocket transport.</p>
 */
public record BaobabRealtimePublishedEvent(
        RealtimeDispatchRequest request,
        RealtimeMessage message,
        RealtimeAudience audience,
        String destination,
        String targetId
) {
}
