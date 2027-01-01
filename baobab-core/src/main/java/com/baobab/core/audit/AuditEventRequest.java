package com.baobab.core.audit;

import java.time.Instant;
import java.util.Map;
import lombok.Builder;

/** Trusted app submissions; values describe an event and never authorize its business action. */
@Builder
public record AuditEventRequest(String action, AuditCategory category, AuditOutcome outcome,
        String label, String referenceType, String referenceId, String referenceName, String source, String operationId,
        String reasonCode, Instant occurredAt, String initiator, Integer httpStatus, String requestPath, Map<String,Object> details) {}
