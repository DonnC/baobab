package com.baobab.core.realtime;

import com.baobab.core.document.GenericDocument;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RealtimeServiceTest {

    @Test
    void shouldNotifySpecificUserThroughPublisher() {
        AtomicReference<String> destination = new AtomicReference<>();
        AtomicReference<RealtimeMessage> messageRef = new AtomicReference<>();
        RealtimeService service = new RealtimeService(new RealtimePublisher() {
            @Override
            public void publishToUser(String userId, String targetDestination, RealtimeMessage message) {
                destination.set(userId + "|" + targetDestination);
                messageRef.set(message);
            }

            @Override
            public void publishToTenant(String tenantId, String targetDestination, RealtimeMessage message) {
            }
        });

        service.publish(RealtimeDispatchRequest.builder()
                .userId("alice")
                .title("Task assigned")
                .message("Review task TSK-001")
                .actionUrl("/desk/task/TSK-001")
                .payload(Map.of("priority", "High"))
                .build());

        assertThat(destination.get()).isEqualTo("alice|/queue/notifications");
        assertThat(messageRef.get()).isNotNull();
        assertThat(messageRef.get().title()).isEqualTo("Task assigned");
    }

    @Test
    void shouldPublishDocumentEventWithDocumentMetadata() {
        AtomicReference<String> destination = new AtomicReference<>();
        AtomicReference<RealtimeMessage> messageRef = new AtomicReference<>();
        RealtimeService service = new RealtimeService(new RealtimePublisher() {
            @Override
            public void publishToUser(String userId, String targetDestination, RealtimeMessage message) {
            }

            @Override
            public void publishToTenant(String tenantId, String targetDestination, RealtimeMessage message) {
                destination.set(tenantId + "|" + targetDestination);
                messageRef.set(message);
            }
        });
        GenericDocument document = new GenericDocument();
        document.setTenantId("tenant-a");
        document.setResourceType("Task");
        document.setName("TSK-001");

        service.publish(RealtimeDispatchRequest.builder()
                .document(document)
                .category("task.updated")
                .title("Task updated")
                .message("Task TSK-001 was updated")
                .actionUrl("/desk/task/TSK-001")
                .payload(Map.of("status", "Open"))
                .build());

        assertThat(destination.get()).isEqualTo("tenant-a|/topic/documents");
        assertThat(messageRef.get().documentType()).isEqualTo("Task");
        assertThat(messageRef.get().payload()).containsEntry("documentType", "Task");
    }
}
