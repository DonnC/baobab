package com.baobab.core.security;

import com.baobab.core.context.BaobabLocal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.io.Serializable;
import java.util.Locale;

@Component
@Slf4j
public class BaobabPermissionEvaluator implements PermissionEvaluator {

    /** Reading a document's form metadata (schema, form runtime), as opposed to its records. */
    public static final String ACTION_SCHEMA = "SCHEMA";

    /** Opening or changing records: by role, or because at least one is shared with the user. Each record is checked when found. */
    public static final String ACTION_READ_RECORDS = "READ_RECORDS";
    public static final String ACTION_WRITE_RECORDS = "WRITE_RECORDS";

    private final BaobabSecurityService securityService;
    private final BaobabRecordAccess recordAccess;

    private final com.baobab.core.metadata.BResourceRegistry registry;

    @org.springframework.beans.factory.annotation.Autowired
    public BaobabPermissionEvaluator(BaobabSecurityService securityService, BaobabRecordAccess recordAccess,
            com.baobab.core.metadata.BResourceRegistry registry) {
        this.recordAccess = recordAccess;
        this.securityService = securityService;
        this.registry = registry;
    }

    public BaobabPermissionEvaluator(BaobabSecurityService securityService, BaobabRecordAccess recordAccess) {
        this(securityService, recordAccess, null);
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
        String upper = action.trim().toUpperCase(Locale.ROOT);
        // Table rows carry their record's permissions but not its record limits: their records are reached only through it.
        if (registry != null && !ACTION_SCHEMA.equals(upper) && !"DESIGN".equals(upper) && registry.isTableRows(documentType)) {
            log.warn("Access Denied: DocumentType={} is kept as table rows, Action={}, User={}", documentType, action, ctx.getUserEmail());
            return false;
        }
        boolean allowed = switch (action.trim().toUpperCase(Locale.ROOT)) {
            // Form metadata, not records: anyone who works with the document or designs it.
            case ACTION_SCHEMA -> securityService.hasDocumentPermission(documentType, "READ")
                    || securityService.hasDocumentPermission(documentType, "CREATE")
                    || securityService.hasDocumentPermission(documentType, "WRITE")
                    || securityService.canDesign(documentType)
                    || recordAccess.canOpenForm(documentType);
            case ACTION_READ_RECORDS -> recordAccess.canReach(documentType, BaobabRecordAccess.READ);
            case ACTION_WRITE_RECORDS -> recordAccess.canReach(documentType, BaobabRecordAccess.WRITE);
            case "DESIGN" -> securityService.canDesign(documentType);
            default -> securityService.hasDocumentPermission(documentType, action);
        };
        if (allowed) {
            return true;
        }

        log.warn("Access Denied: DocumentType={}, Action={}, User={}", documentType, action,
                ctx.getUserEmail());
        return false;
    }
}
