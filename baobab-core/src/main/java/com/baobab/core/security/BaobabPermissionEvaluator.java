package com.baobab.core.security;

import com.baobab.core.context.BaobabLocal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.io.Serializable;

@Component
@Slf4j
public class BaobabPermissionEvaluator implements PermissionEvaluator {

    private final BaobabSecurityService securityService;

    public BaobabPermissionEvaluator(BaobabSecurityService securityService) {
        this.securityService = securityService;
    }

    @Override
    public boolean hasPermission(Authentication authentication, Object targetDomainObject, Object permission) {
        if (targetDomainObject == null) {
            return false;
        }
        String docType = targetDomainObject.toString();
        String action = permission.toString();
        return evaluatePermission(docType, action);
    }

    @Override
    public boolean hasPermission(Authentication authentication, Serializable targetId, String targetType,
            Object permission) {
        return evaluatePermission(targetType, permission.toString());
    }

    private boolean evaluatePermission(String docType, String action) {
        TenantExecution execution = TenantContext.current().orElse(null);
        if (execution != null && execution.systemMode()) {
            return true;
        }

        BaobabLocal.Context ctx = BaobabLocal.get();
        if (securityService.hasDocumentPermission(docType, action)) {
            return true;
        }

        log.warn("Access Denied: DocType={}, Action={}, User={}", docType, action,
                ctx.getUserEmail());
        return false;
    }
}
