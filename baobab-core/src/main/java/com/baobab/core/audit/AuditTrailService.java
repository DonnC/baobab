package com.baobab.core.audit;

import com.baobab.core.document.Document;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@Slf4j
public class AuditTrailService {

    private final BResourceRegistry resourceRegistry;

    public AuditTrailService(HookManager hookManager, BResourceRegistry resourceRegistry) {
        this.resourceRegistry = resourceRegistry;
        // Register global hooks
        hookManager.registerSystemHook(HookEvent.BEFORE_SAVE, this::injectSystemMetadata);
        hookManager.registerSystemAsyncHook(HookEvent.AFTER_SAVE, this::trackChangesIfEnabled);
    }

    private void injectSystemMetadata(Document doc, HookContext ctx) {
        Instant now = Instant.now();
        String actor = ctx.userId();

        if (doc.getCreatedAt() == null) {
            doc.setCreatedAt(now);
            doc.setCreatedBy(actor);
            doc.setOwner(actor);
            doc.setVersion(0L);
        }

        doc.setModifiedAt(now);
        doc.setModifiedBy(actor);
    }

    private void trackChangesIfEnabled(Document doc, HookContext ctx) {
        String documentType = (String) ctx.metadata().get("documentType");
        if (documentType == null)
            return;

        try {
            BResourceDefinition definition = resourceRegistry.getRequired(documentType);
            if (definition.trackChanges()) {
                log.info("Auditing changes for {}/{}", documentType, doc.getName());
                // In a mature implementation, this would diff the document and store in
                // AuditLog table
            }
        } catch (Exception e) {
            log.warn("Failed to audit document {}: {}", doc.getName(), e.getMessage());
        }
    }
}
