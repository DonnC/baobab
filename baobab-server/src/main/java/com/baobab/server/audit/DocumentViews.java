package com.baobab.server.audit;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.TenantContext;
import com.baobab.core.unique.BaobabUniques;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records who opened a record, for document types that track views. Off unless a type or the server asks for it.
 * Each opening also counts the person once a day for the record, so Desk can say how many people saw it this week.
 */
@Component
public class DocumentViews {
    /** Days of people kept per record: one more than the week shown. */
    static final int SEEN_DAYS = 8;
    private final BResourceRegistry registry;
    private final Set<String> tracked;
    private BaobabUniques uniques;

    public DocumentViews(BResourceRegistry registry, @Value("${baobab.audit.track-views:}") Set<String> tracked) {
        this.registry = registry;
        this.tracked = tracked;
    }

    @Autowired(required = false)
    void uniques(BaobabUniques uniques) {
        this.uniques = uniques;
    }

    /** True when openings of this document type are recorded. */
    public boolean tracks(String documentType) {
        return tracked.contains(documentType) || registry.find(documentType).filter(BResourceDefinition::trackViews).isPresent();
    }

    /** People who opened the record in the last 7 days, each once; -1 when its type does not track views. */
    public long seenThisWeek(String documentType, String name) {
        if (uniques == null || !tracks(documentType)) return -1;
        return uniques.named(seenName(documentType, name)).keepingDays(SEEN_DAYS).countLastDays(7);
    }

    /** One count per record, under a fixed-length name whatever the record is called. */
    static String seenName(String documentType, String name) {
        return "baobab.seen." + UUID.nameUUIDFromBytes((documentType + "/" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** The request filter writes it with the request's outcome, as the one event of this read. */
    public void opened(String documentType, BaobabDocument document) {
        if (document.getId() != null && tracks(documentType)) {
            AuditExecutionContext.action(AuditFields.DOCUMENT_VIEWED, AuditCategory.DOCUMENT);
            AuditExecutionContext.target(documentType, document);
            String person = TenantContext.current().map(execution -> execution.userId()).orElse(null);
            if (uniques != null && person != null && document.getName() != null) {
                try {
                    uniques.named(seenName(documentType, document.getName())).keepingDays(SEEN_DAYS)
                            .add(person.toLowerCase(Locale.ROOT));
                } catch (RuntimeException unavailable) {
                    // A courtesy count; the opening is still recorded in the audit trail.
                }
            }
        }
    }
}
