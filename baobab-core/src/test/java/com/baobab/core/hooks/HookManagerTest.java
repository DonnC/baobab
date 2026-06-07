package com.baobab.core.hooks;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class HookManagerTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldExecuteDocumentHookWithContext() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        HookManager hookManager = new HookManager();
        GenericDocument document = new GenericDocument();
        AtomicReference<String> seenUser = new AtomicReference<>();
        AtomicReference<String> seenTenant = new AtomicReference<>();

        hookManager.register("Task", HookEvent.BEFORE_SAVE, (doc, context) -> {
            seenUser.set(context.userId());
            seenTenant.set(context.tenantId());
            // Use getData() map directly — the canonical way to set dynamic fields
            doc.getData().put("validated", true);
        });

        hookManager.execute("Task", HookEvent.BEFORE_SAVE, document,
                HookContext.fromTenantContext(Map.of("requestId", "req-1")));

        assertThat(seenUser.get()).isEqualTo("alice");
        assertThat(seenTenant.get()).isEqualTo("tenant-a");
        assertThat(document.getData()).containsEntry("validated", true);
    }
}
