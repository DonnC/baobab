package com.baobab.core.security;

import com.baobab.core.context.BaobabLocal;
import com.baobab.core.metadata.BResourceRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.io.Serializable;

@Component
@Slf4j
public class BaobabPermissionEvaluator implements PermissionEvaluator {

    private final BaobabSecurityService securityService;
    private final BResourceRegistry resourceRegistry;

    public BaobabPermissionEvaluator(BaobabSecurityService securityService, BResourceRegistry resourceRegistry) {
        this.securityService = securityService;
        this.resourceRegistry = resourceRegistry;
    }

    @Override
    public boolean hasPermission(Authentication authentication, Object targetDomainObject, Object permission) {
        if (targetDomainObject == null) {
            return false;
        }
        String documentType = targetDomainObject.toString();
        String action = permission.toString();
        return evaluatePermission(documentType, action);
    }

    @Override
    public boolean hasPermission(Authentication authentication, Serializable targetId, String targetType,
            Object permission) {
        return evaluatePermission(targetType, permission.toString());
    }

    private boolean evaluatePermission(String documentType, String action) {
        TenantExecution execution = TenantContext.current().orElse(null);
        if (execution != null && execution.systemMode()) {
            return true;
        }

        BaobabLocal.Context ctx = BaobabLocal.get();
        if (securityService.hasDocumentPermission(documentType, action)) {
            return true;
        }
        if (securityService.hasAuthoringAccess()
                && ("DESIGN".equalsIgnoreCase(action) || "READ".equalsIgnoreCase(action))
                && (resourceRegistry.find(documentType).isPresent() || "DESIGN".equalsIgnoreCase(action))) {
            return true;
        }

        log.warn("Access Denied: DocumentType={}, Action={}, User={}", documentType, action,
                ctx.getUserEmail());
        return false;
    }
}
