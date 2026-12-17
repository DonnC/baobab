package com.baobab.core.realtime;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.context.ApplicationEventPublisher;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.baobab.core.utils.BaobabTextUtils.hasText;

public class RealtimeService {

    private final RealtimePublisher realtimePublisher;
    private final ApplicationEventPublisher applicationEventPublisher;

    public RealtimeService(RealtimePublisher realtimePublisher) {
        this(realtimePublisher, null);
    }

    public RealtimeService(RealtimePublisher realtimePublisher, ApplicationEventPublisher applicationEventPublisher) {
        this.realtimePublisher = realtimePublisher;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    public void publish(RealtimeDispatchRequest request) {
        if (request == null) {
            throw new BaobabValidationException("Realtime dispatch request is required.");
        }

        if (hasText(request.userId())) {
            publishUser(request);
            return;
        }

        if (request.document() != null || hasText(request.tenantId())) {
            publishTenant(request);
            return;
        }

        throw new BaobabValidationException("Realtime dispatch requires a userId, tenantId, or document.");
    }

    /**
     * Tells open pages that records of this type changed, so they ask for their numbers and lists again. Saving and
     * deleting through Baobab already does it; call this after changing records with your own SQL. It is sent once the
     * transaction commits, names only the type, and reaches only people who may read it.
     */
    public void changed(String documentType) {
        if (applicationEventPublisher != null) {
            TenantContext.current().ifPresent(execution ->
                    applicationEventPublisher.publishEvent(new DocumentsChangedEvent(execution.tenantId(), documentType)));
        }
    }

    private void publishUser(RealtimeDispatchRequest request) {
        String destination = defaultUserDestination(request.destination());
        RealtimeMessage message = RealtimeMessage.builder()
                .category(defaultCategory(request.category()))
                .title(request.title())
                .message(request.message())
                .actionUrl(request.actionUrl())
                .payload(request.payload())
                .build();
        realtimePublisher.publishToUser(
                request.userId(),
                destination,
                message);
        publishLocalEvent(request, message, RealtimeAudience.USER, destination, request.userId());
    }

    private void publishTenant(RealtimeDispatchRequest request) {
        String tenantId = resolveTenantId(request);
        if (!hasText(tenantId)) {
            return;
        }
        BaobabDocument document = request.document();
        String destination = defaultTenantDestination(request.destination(), document);
        RealtimeMessage message = RealtimeMessage.builder()
                .category(request.category())
                .title(request.title())
                .message(request.message())
                .actionUrl(request.actionUrl())
                .documentType(documentType(document))
                .documentName(document == null ? null : document.getName())
                .payload(mergedPayload(document, request.payload()))
                .build();
        realtimePublisher.publishToTenant(
                tenantId,
                destination,
                message);
        publishLocalEvent(request, message, RealtimeAudience.TENANT, destination, tenantId);
    }

    private String resolveTenantId(RealtimeDispatchRequest request) {
        if (hasText(request.tenantId())) {
            return request.tenantId();
        }
        if (request.document() != null && hasText(request.document().getTenantId())) {
            return request.document().getTenantId();
        }
        return TenantContext.current().map(execution -> execution.tenantId()).orElse(null);
    }

    private String defaultUserDestination(String destination) {
        return hasText(destination)
                ? destination
                : BaobabConstants.RealtimeDestinations.USER_NOTIFICATIONS;
    }

    private String defaultTenantDestination(String destination, BaobabDocument document) {
        if (hasText(destination)) {
            return destination;
        }
        if (document != null) {
            return BaobabConstants.RealtimeDestinations.DOCUMENT_EVENTS;
        }
        throw new BaobabValidationException("Tenant realtime dispatch requires a destination.");
    }

    private String defaultCategory(String category) {
        return hasText(category) ? category : "notification";
    }

    private String documentType(BaobabDocument document) {
        if (document == null) {
            return null;
        }
        if (hasText(document.getResourceType())) {
            return document.getResourceType();
        }
        return document.getClass().getSimpleName();
    }

    private Map<String, Object> mergedPayload(BaobabDocument document, Map<String, Object> payload) {
        Map<String, Object> mergedPayload = new LinkedHashMap<>();
        if (payload != null) {
            mergedPayload.putAll(payload);
        }
        if (document != null) {
            mergedPayload.put(BaobabConstants.Metadata.DOCUMENT_TYPE, documentType(document));
            mergedPayload.put(BaobabConstants.FIELD_NAME, document.getName());
            mergedPayload.put(BaobabConstants.FIELD_ID, document.getId() == null ? null : document.getId().toString());
        }
        return mergedPayload;
    }

    private void publishLocalEvent(
            RealtimeDispatchRequest request,
            RealtimeMessage message,
            RealtimeAudience audience,
            String destination,
            String targetId) {
        if (applicationEventPublisher == null) {
            return;
        }
        applicationEventPublisher.publishEvent(
                new BaobabRealtimePublishedEvent(request, message, audience, destination, targetId));
    }
}
