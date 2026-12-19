package com.baobab.core.audit;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One recorded step of a person or a record.
 *
 * @param name the Audit Event behind it
 * @param label what an app calls it, or null
 * @param code the error code of a refusal or failure
 * @param reference finds everything recorded for the same request
 * @param session which sign-in it belongs to; events recorded outside one have none
 * @param changes field values before and after, for documents that track changes, as the reader may see them
 */
public record ActivityStep(String name, Instant at, String action, @Nullable String label, String category, String outcome,
        String actor, @Nullable String documentType, @Nullable String documentId, @Nullable String documentName,
        @Nullable String method, @Nullable String path, @Nullable String code, @Nullable String reference,
        @Nullable String session, @Nullable String clientIp, @Nullable String userAgent,
        Map<String, Object> details, List<Change> changes) {

    ActivityStep in(String session) {
        return new ActivityStep(name, at, action, label, category, outcome, actor, documentType, documentId, documentName,
                method, path, code, reference, session, clientIp, userAgent, details, changes);
    }

    public record Change(String field, String label, @Nullable Object before, @Nullable Object after) {
    }
}
