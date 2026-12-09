package com.baobab.server.ai;

import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.context.BaobabLocal;
import com.baobab.core.security.BaobabSecurityContextHolder;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * The signed-in user's request context, captured on the request thread and restored on the assistant's worker
 * thread, so tools run with exactly the user's workspace, roles, permissions and audit identity.
 */
record AiRequestContext(BaobabLocal.Context local, TenantExecution tenant, BaobabSecuritySnapshot snapshot,
                        SecurityContext security, AuditExecutionContext.State audit) {

    static AiRequestContext capture() {
        SecurityContext copy = SecurityContextHolder.createEmptyContext();
        copy.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        return new AiRequestContext(BaobabLocal.get(), TenantContext.requireCurrent(),
                BaobabSecurityContextHolder.current().orElse(null), copy,
                AuditExecutionContext.current().isPresent() ? AuditExecutionContext.snapshot() : null);
    }

    void run(Runnable work) {
        BaobabLocal.setContext(local);
        TenantContext.setCurrent(tenant);
        if (snapshot != null) BaobabSecurityContextHolder.set(snapshot);
        SecurityContextHolder.setContext(security);
        try (var ignored = audit == null ? null : AuditExecutionContext.restore(audit)) {
            work.run();
        } finally {
            BaobabSecurityContextHolder.clear();
            TenantContext.clear();
            BaobabLocal.clear();
            SecurityContextHolder.clearContext();
        }
    }

    String user() { return tenant.userId(); }

    String workspace() { return tenant.tenantId(); }
}
