package com.baobab.server.realtime;

import com.baobab.core.realtime.RealtimeMessage;
import com.baobab.core.realtime.RealtimePublisher;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.Map;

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
        // Document events carry their type so delivery can skip users who may not read it.
        Map<String, Object> headers = message.documentType() == null
                ? Map.of()
                : Map.of(BaobabRealtimeSecurity.DOCUMENT_TYPE_HEADER, message.documentType());
        messagingTemplate.convertAndSend(tenantScopedDestination(tenantId, destination), message, headers);
    }

    /** Always the given tenant's topic: a destination naming another tenant is not honoured. */
    static String tenantScopedDestination(String tenantId, String destination) {
        String prefix = BaobabConstants.RealtimeDestinations.TENANT_ACTIVITY_PREFIX;
        String path = destination;
        if (path.startsWith(prefix)) {
            String rest = path.substring(prefix.length());
            int slash = rest.indexOf('/');
            path = slash < 0 ? "" : rest.substring(slash);
        } else if (path.startsWith("/topic/")) {
            path = path.substring("/topic".length());
        }
        return prefix + tenantId + (path.startsWith("/") || path.isEmpty() ? path : "/" + path);
    }
}
