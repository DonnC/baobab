package com.baobab.core.audit;

import com.baobab.core.document.Document;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookManager;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class AuditTrailService {

    public AuditTrailService(HookManager hookManager) {
        // Register global hooks using camelCase naming
        hookManager.registerSystemHook("beforeInsert", this::beforeInsert);
        hookManager.registerSystemHook("beforeUpdate", this::beforeUpdate);
    }

    private void beforeInsert(Document doc, HookContext ctx) {
        Instant now = Instant.now();
        doc.setCreatedAt(now);
        doc.setCreatedBy(ctx.userId());
        doc.setOwner(ctx.userId());
        doc.setModifiedAt(now);
        doc.setModifiedBy(ctx.userId());
        doc.setVersion(1L);
    }

    private void beforeUpdate(Document doc, HookContext ctx) {
        doc.setModifiedAt(Instant.now());
        doc.setModifiedBy(ctx.userId());
        doc.setVersion((doc.getVersion() == null ? 0L : doc.getVersion()) + 1);
    }
}
