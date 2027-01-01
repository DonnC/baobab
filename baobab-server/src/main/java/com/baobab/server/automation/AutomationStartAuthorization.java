package com.baobab.server.automation;

import java.util.Collection;
import com.baobab.core.Baobab;
import com.baobab.core.automation.AutomationDefinition;
import com.baobab.core.automation.RunOrigin;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.TenantContext;

/**
 * Who may start a run.
 * <ul>
 *   <li>A run about a document: anyone who may write that document, within their record scopes.</li>
 *   <li>A run without one: the workflow's {@code startRoles}, or automation operators when it declares none.</li>
 * </ul>
 * The run then records the document by id, as links do.
 */
final class AutomationStartAuthorization {
    private AutomationStartAuthorization() {}

    /**
     * @param reference the document's name or id; resolved as the current user, so a document outside their
     *                  record scope is reported as not found
     * @param roles     the caller's roles, for bots that name start roles
     */
    static RunOrigin authorize(AutomationDefinition definition, String parentRun, String referenceType, String reference, Collection<String> roles) {
        if ((referenceType == null || referenceType.isBlank()) != (reference == null || reference.isBlank()))
            throw new IllegalArgumentException("A reference needs both a document type and a document name");
        RunOrigin origin;
        if (referenceType != null && !referenceType.isBlank()) {
            Baobab.requirePermission(referenceType, "WRITE");
            var document = Baobab.get(referenceType, reference)
                    // A record only shared with them does not let someone start work on it.
                    .filter(found -> Baobab.can(found, BaobabRecordAccess.DIRECT))
                    .orElseThrow(() -> new BaobabNotFoundException(referenceType, reference));
            origin = RunOrigin.reference(referenceType, String.valueOf(document.getId()));
        } else {
            boolean allowed = AutomationAuthorization.operates()
                    || definition.startRoles().stream().anyMatch(roles::contains);
            if (!allowed) throw new BaobabPermissionDeniedException("Not permitted to start " + definition.name());
            origin = RunOrigin.NONE;
        }
        return parentRun == null || parentRun.isBlank() ? origin : origin.withParent(parentRun);
    }
}
