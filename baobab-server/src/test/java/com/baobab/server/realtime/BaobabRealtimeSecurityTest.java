package com.baobab.server.realtime;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.security.BaobabCurrentUser;
import com.baobab.core.security.BaobabDocumentPermission;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BaobabRealtimeSecurityTest {

    private final BaobabSecurityService security = mock(BaobabSecurityService.class);
    private final BaobabRealtimeSecurity realtime = new BaobabRealtimeSecurity(security);
    private final ChannelInterceptor inbound = realtime.inbound();
    private final ChannelInterceptor outbound = realtime.outbound();

    @Test
    void connectionsSubscribeOnlyToTheirOwnUserAndTenant() {
        connect("s1", "tenant-alpha");

        inbound.preSend(subscribe("s1", "/topic/tenant/tenant-alpha/documents"), null);
        inbound.preSend(subscribe("s1", "/user/queue/notifications"), null);
        for (String forbidden : List.of("/topic/tenant/tenant-beta/documents", "/topic/documents",
                "/queue/notifications", "/topic/tenant/tenant-alpha/../tenant-beta/documents")) {
            assertThatThrownBy(() -> inbound.preSend(subscribe("s1", forbidden), null)).as(forbidden)
                    .isInstanceOf(MessageDeliveryException.class);
        }
    }

    @Test
    void clientsCannotPublishOrConnectWithoutSigningIn() {
        connect("s2", "tenant-alpha");
        Message<?> send = message(SimpMessageType.MESSAGE, "s2", "/topic/tenant/tenant-alpha/documents", attributes("tenant-alpha"));
        assertThatThrownBy(() -> inbound.preSend(send, null)).isInstanceOf(MessageDeliveryException.class);

        Message<?> anonymous = message(SimpMessageType.CONNECT, "s3", null, new HashMap<>());
        assertThatThrownBy(() -> inbound.preSend(anonymous, null)).isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void documentEventsReachOnlyUsersWhoMayReadThatDocument() {
        connect("s4", "tenant-alpha");
        when(security.resolveSnapshot(anyString(), anyString(), anyBoolean())).thenReturn(snapshot(Map.of(
                "Task", new BaobabDocumentPermission(true, true, false, false, false, false))));

        assertThat(outbound.preSend(event("s4", "Task"), null)).isNotNull();
        assertThat(outbound.preSend(event("s4", "Salary"), null)).as("no read on Salary").isNull();
        assertThat(outbound.preSend(event("unknown-session", "Task"), null)).as("unknown connection").isNull();
    }

    @Test
    void publishingAlwaysTargetsThePublishersTenant() {
        assertThat(StompRealtimePublisher.tenantScopedDestination("alpha", "/topic/documents"))
                .isEqualTo("/topic/tenant/alpha/documents");
        assertThat(StompRealtimePublisher.tenantScopedDestination("alpha", "/topic/tenant/beta/documents"))
                .isEqualTo("/topic/tenant/alpha/documents");
        assertThat(StompRealtimePublisher.tenantScopedDestination("alpha", "alerts"))
                .isEqualTo("/topic/tenant/alpha/alerts");
    }

    private void connect(String session, String tenant) {
        inbound.preSend(message(SimpMessageType.CONNECT, session, null, attributes(tenant)), null);
    }

    private static Message<?> subscribe(String session, String destination) {
        return message(SimpMessageType.SUBSCRIBE, session, destination, attributes("tenant-alpha"));
    }

    private static Message<?> event(String session, String documentType) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setSessionId(session);
        headers.setDestination("/topic/tenant/tenant-alpha/documents");
        headers.setHeader(BaobabRealtimeSecurity.DOCUMENT_TYPE_HEADER, documentType);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }

    private static Message<?> message(SimpMessageType type, String session, String destination, Map<String, Object> attributes) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(type);
        headers.setSessionId(session);
        headers.setSessionAttributes(attributes);
        if (destination != null) {
            headers.setDestination(destination);
        }
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }

    private static Map<String, Object> attributes(String tenant) {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(BaobabRealtimeSecurity.TENANT, tenant);
        attributes.put(BaobabRealtimeSecurity.ACTOR, "clerk@example.org");
        return attributes;
    }

    private static BaobabSecuritySnapshot snapshot(Map<String, BaobabDocumentPermission> documents) {
        BaobabCurrentUser user = new BaobabCurrentUser("clerk@example.org", "clerk@example.org", "Clerk", true,
                "Active", List.of("Clerk"), "Clerk");
        return new BaobabSecuritySnapshot("tenant-alpha", false, user, Map.of(), documents);
    }
}
