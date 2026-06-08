package com.baobab.core.realtime;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;

import java.util.LinkedHashMap;
import java.util.Map;

public class RealtimeService {

    private final RealtimePublisher realtimePublisher;

    public RealtimeService(RealtimePublisher realtimePublisher) {
        this.realtimePublisher = realtimePublisher;
    }

    public void notifyUser(String userId, String title, String message, String actionUrl, Map<String, Object> payload) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        realtimePublisher.publishToUser(
                userId,
                BaobabConstants.RealtimeDestinations.USER_NOTIFICATIONS,
                new RealtimeMessage(
                        "notification",
                        title,
                        message,
                        actionUrl,
                        null,
                        null,
                        null,
                        payload));
    }

    public void broadcastTenant(String tenantId, String destination, String category, String title, String message,
            String actionUrl, Map<String, Object> payload) {
        if (tenantId == null || tenantId.isBlank()) {
            return;
        }
        realtimePublisher.publishToTenant(
                tenantId,
                destination,
                new RealtimeMessage(category, title, message, actionUrl, null, null, null, payload));
    }

    public void publishDocumentEvent(String tenantId, String destination, String category, BaobabDocument document,
            String title, String message, String actionUrl, Map<String, Object> payload) {
        Map<String, Object> mergedPayload = new LinkedHashMap<>();
        if (payload != null) {
            mergedPayload.putAll(payload);
        }
        mergedPayload.put(BaobabConstants.Metadata.DOCUMENT_TYPE, document.getResourceType());
        mergedPayload.put(BaobabConstants.FIELD_NAME, document.getName());
        mergedPayload.put(BaobabConstants.FIELD_ID, document.getId() == null ? null : document.getId().toString());
        realtimePublisher.publishToTenant(
                tenantId,
                destination,
                new RealtimeMessage(
                        category,
                        title,
                        message,
                        actionUrl,
                        document.getResourceType(),
                        document.getName(),
                        null,
                        mergedPayload));
    }

    public void publishDocumentEvent(BaobabDocument document, String category, String title, String message,
            String actionUrl, Map<String, Object> payload) {
        String tenantId = document.getTenantId() != null && !document.getTenantId().isBlank()
                ? document.getTenantId()
                : TenantContext.current().map(execution -> execution.tenantId()).orElse(null);
        publishDocumentEvent(
                tenantId,
                BaobabConstants.RealtimeDestinations.DOCUMENT_EVENTS,
                category,
                document,
                title,
                message,
                actionUrl,
                payload);
    }
}
