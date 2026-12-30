package com.baobab.server.settings;

import com.baobab.core.exception.BaobabMaintenanceException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Set;

/**
 * While a workspace is in maintenance (System Settings → Security), people other than System Managers cannot
 * create, change or delete records. Reading still works, sign-in still works, and the framework's own jobs carry on.
 * The check sits in the permission layer, so it covers every way a person changes records: Desk, REST, portals,
 * workflow actions and uploads.
 */
@Component
class MaintenanceGuard {
    private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS");

    MaintenanceGuard(BaobabSecurityService security, WorkspaceSettings settings) {
        security.guardChanges((documentType, action) -> {
            HttpServletRequest request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                    ? attributes.getRequest() : null;
            // Not a person's request (a job, a hook after commit), or one that only reads: nothing to pause.
            if (request == null || request.getRequestURI().substring(request.getContextPath().length()).startsWith("/api/auth/")) return false;
            var execution = TenantContext.current().orElse(null);
            if (execution == null || execution.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)) return false;
            var notice = settings.of(execution.tenantId()).notice();
            if (!notice.maintenance()) return false;
            // Only a request that could change something remembers why: a read's refusals stay plain permission answers.
            if (!READS.contains(request.getMethod())) request.setAttribute(BaobabMaintenanceException.REQUEST_ATTRIBUTE,
                    notice.maintenanceMessage().isBlank()
                            ? "Changes are paused for maintenance. You can still look things up; try again when it is over."
                            : notice.maintenanceMessage());
            return true;
        });
    }
}
