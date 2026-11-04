package com.baobab.server.realtime;

import com.baobab.core.realtime.RealtimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class StompRealtimePublisherTest {

    @Test
    void shouldPublishUserAndTenantMessagesToExpectedDestinations() {
        SimpMessagingTemplate messagingTemplate = mock(SimpMessagingTemplate.class);
        StompRealtimePublisher publisher = new StompRealtimePublisher(messagingTemplate);
        RealtimeMessage message = new RealtimeMessage("notification", "Assigned", "Task assigned", "/desk/task/TSK-001",
                "Task", "TSK-001", null, Map.of());

        publisher.publishToUser("alice", "/queue/notifications", message);
        publisher.publishToTenant("tenant-a", "/topic/documents", message);

        verify(messagingTemplate).convertAndSendToUser("alice", "/queue/notifications", message);
        // Document events carry their type, so delivery can skip users who may not read it.
        verify(messagingTemplate).convertAndSend("/topic/tenant/tenant-a/documents", message,
                Map.<String, Object>of(BaobabRealtimeSecurity.DOCUMENT_TYPE_HEADER, "Task"));
    }
}
