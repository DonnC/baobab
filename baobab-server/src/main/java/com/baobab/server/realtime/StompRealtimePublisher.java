package com.baobab.server.realtime;

import com.baobab.core.realtime.RealtimeMessage;
import com.baobab.core.realtime.RealtimePublisher;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.messaging.simp.SimpMessagingTemplate;

public class StompRealtimePublisher implements RealtimePublisher {

    private final SimpMessagingTemplate messagingTemplate;

    public StompRealtimePublisher(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @Override
    public void publishToUser(String userId, String destination, RealtimeMessage message) {
        messagingTemplate.convertAndSendToUser(userId, destination, message);
    }

    @Override
    public void publishToTenant(String tenantId, String destination, RealtimeMessage message) {
        if (destination.startsWith(BaobabConstants.RealtimeDestinations.TENANT_ACTIVITY_PREFIX)) {
            messagingTemplate.convertAndSend(destination, message);
            return;
        }
        messagingTemplate.convertAndSend(tenantScopedDestination(tenantId, destination), message);
    }

    private String tenantScopedDestination(String tenantId, String destination) {
        String normalized = destination.startsWith("/topic/") ? destination.substring("/topic".length()) : destination;
        return BaobabConstants.RealtimeDestinations.TENANT_ACTIVITY_PREFIX + tenantId + normalized;
    }
}
