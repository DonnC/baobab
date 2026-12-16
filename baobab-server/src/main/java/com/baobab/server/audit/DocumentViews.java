package com.baobab.server.audit;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Records who opened a record, for document types that track views. Off unless a type or the server asks for it. */
@Component
public class DocumentViews {
    private final BResourceRegistry registry;
    private final Set<String> tracked;

    public DocumentViews(BResourceRegistry registry, @Value("${baobab.audit.track-views:}") Set<String> tracked) {
        this.registry = registry;
        this.tracked = tracked;
    }

    /** The request filter writes it with the request's outcome, as the one event of this read. */
    public void opened(String documentType, BaobabDocument document) {
        if (document.getId() != null && (tracked.contains(documentType)
                || registry.find(documentType).filter(BResourceDefinition::trackViews).isPresent())) {
            AuditExecutionContext.action(AuditFields.DOCUMENT_VIEWED, AuditCategory.DOCUMENT);
            AuditExecutionContext.target(documentType, document);
        }
    }
}
