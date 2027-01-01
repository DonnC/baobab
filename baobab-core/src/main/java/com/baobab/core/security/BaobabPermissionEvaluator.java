package com.baobab.core.security;

import com.baobab.core.context.BaobabLocal;
import com.baobab.core.metadata.BResourceRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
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

    private final BResourceRegistry registry;

    @Autowired
    public BaobabPermissionEvaluator(BaobabSecurityService securityService, BaobabRecordAccess recordAccess,
            BResourceRegistry registry) {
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

    /**
     * One record, by name or id: {@code hasPermission(#id, 'Invoice', 'approve')} answers for that record, with its
     * record scopes, shares and the caller's relations to it. A record that does not exist, or is out of reach, is
     * not allowed. {@code READ_RECORDS} and {@code WRITE_RECORDS} mean READ and WRITE here.
     */
    @Override
    public boolean hasPermission(Authentication authentication, Serializable targetId, String targetType,
            Object permission) {
        if (targetId == null || targetType == null || permission == null) {
            return false;
        }
        TenantExecution execution = TenantContext.current().orElse(null);
        if (execution != null && execution.systemMode()) {
            return true;
        }
        if (registry != null && registry.isTableRows(targetType)) {
            return false;
        }
        String upper = permission.toString().trim().toUpperCase(Locale.ROOT);
        String action = switch (upper) {
            case ACTION_READ_RECORDS, "READ" -> BaobabRecordAccess.READ;
            case ACTION_WRITE_RECORDS, "WRITE" -> BaobabRecordAccess.WRITE;
            case ACTION_SCHEMA, "DESIGN" -> null;
            default -> permission.toString().trim();
        };
        if (action == null) {
            return evaluatePermission(targetType, upper);
        }
        boolean allowed = recordAccess.allows(targetType, action, targetId.toString());
        if (!allowed) {
            log.warn("Access Denied: DocumentType={}, Record={}, Action={}, User={}", targetType, targetId, action,
                    BaobabLocal.get().getUserEmail());
        }
        return allowed;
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
