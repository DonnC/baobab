package com.baobab.core.security;

import com.baobab.core.context.BaobabLocal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.io.Serializable;
import java.util.List;

@Component
@Slf4j
public class BaobabPermissionEvaluator implements PermissionEvaluator {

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
        BaobabLocal.Context ctx = BaobabLocal.get();
        List<String> roles = ctx.getRoles();

        if (roles == null || roles.isEmpty()) {
            log.warn("Access Denied: User {} has no roles", ctx.getUserEmail());
            return false;
        }

        // 'System Manager' has universal access
        if (roles.contains("System Manager")) {
            return true;
        }

        // TODO: Query BaobabDB or Cache for RolePermission evaluation
        // Role Permission records define if a Role has READ/WRITE/CREATE/DELETE to a
        // specific DocType.
        // For now, we deny by default if not System Manager.
        log.warn("Access Denied: Role permissions not mapped yet for DocType={}, Action={}, User={}", docType, action,
                ctx.getUserEmail());
        return false;
    }
}
