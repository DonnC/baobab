package com.baobab.server.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.baobab.core.realtime.RealtimeMessage;
import com.baobab.core.realtime.RealtimePublisher;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.MemorySiteEventTransport;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class SiteWideRealtimePublisherTest {

    record Sent(String to, String target, String destination, RealtimeMessage message) {
    }

    static final class Recording implements RealtimePublisher {
        final List<Sent> sent = new CopyOnWriteArrayList<>();

        @Override
        public void publishToUser(String userId, String destination, RealtimeMessage message) {
            sent.add(new Sent("user", userId, destination, message));
        }

        @Override
        public void publishToTenant(String tenantId, String destination, RealtimeMessage message) {
            sent.add(new Sent("tenant", tenantId, destination, message));
        }
    }

    @Test
    void aHintReachesClientsOnEveryServerOnce() {
        MemorySiteEventTransport wire = new MemorySiteEventTransport();
        Recording localA = new Recording();
        Recording localB = new Recording();
        SiteWideRealtimePublisher serverA = new SiteWideRealtimePublisher(localA, new BaobabSiteEvents(wire));
        new SiteWideRealtimePublisher(localB, new BaobabSiteEvents(wire));
        RealtimeMessage hint = RealtimeMessage.builder().category("document").documentType("Task").documentName("TASK-1")
                .payload(Map.of("action", "saved")).build();

        serverA.publishToTenant("alpha", "/topic/tenant/alpha/documents", hint);
        serverA.publishToUser("u1", "/queue/notifications", hint);

        await().atMost(Duration.ofSeconds(2)).until(() -> localB.sent.size() == 2);
        assertThat(localA.sent).hasSize(2);
        Sent tenant = localB.sent.stream().filter(s -> s.to().equals("tenant")).findFirst().orElseThrow();
        assertThat(tenant.target()).isEqualTo("alpha");
        assertThat(tenant.message().documentType()).isEqualTo("Task");
        assertThat(tenant.message().documentName()).isEqualTo("TASK-1");
        assertThat(tenant.message().payload()).containsEntry("action", "saved");
        assertThat(localB.sent.stream().filter(s -> s.to().equals("user")).findFirst().orElseThrow().target()).isEqualTo("u1");
        await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(1)).until(() -> localA.sent.size() == 2);
    }
}
