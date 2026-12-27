package com.baobab.server.notification;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * A rule's Printout layout must be a Print Layout of the rule's own document, and only someone with the Send full printouts
 * right may print it as the workspace, since that sends the whole record to whoever the rule names.
 */
@Component
@com.baobab.core.controller.BaobabActions(document = BaobabConstants.Resources.NOTIFICATION_RULE,
        value = com.baobab.core.notification.ChannelAttachment.SEND_FULL_PRINTOUTS)
class NotificationRuleChecks {

    private final DocumentService<BaobabDocument> documents;
    private final com.baobab.core.security.BaobabSecurityService security;

    NotificationRuleChecks(@Lazy DocumentService<BaobabDocument> documents, @Lazy com.baobab.core.security.BaobabSecurityService security) {
        this.documents = documents;
        this.security = security;
    }

    @BaobabHook(resource = BaobabConstants.Resources.NOTIFICATION_RULE, event = HookEvent.BEFORE_SAVE)
    public void beforeSave(HookContext context) {
        BaobabDocument rule = context.document();
        if (rule == null) return;
        if (NotificationRules.PRINTED_AS_WORKSPACE.equals(text(rule.fieldValue("printout_as")))
                && com.baobab.core.utils.BaobabFieldValues.isTruthy(rule.fieldValue("attach_printout"))
                && !security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION_RULE, com.baobab.core.notification.ChannelAttachment.SEND_FULL_PRINTOUTS)) {
            throw new com.baobab.core.exception.BaobabPermissionDeniedException(
                    "Printed as: you may not send full printouts. Choose Each recipient, or ask for Notification Rule's Send full printouts right.");
        }
        String layout = text(rule.fieldValue("printout_layout"));
        if (layout.isEmpty()) return;
        String type = text(rule.fieldValue("document_type"));
        BaobabDocument found = TenantContext.callAs(TenantContext.system(context.tenantId()),
                () -> documents.getDocument(BaobabConstants.Resources.PRINT_LAYOUT, layout).orElse(null));
        if (found == null || !Objects.equals(text(found.fieldValue("document_type")), type)) {
            throw new BaobabValidationException("Printout layout: choose a Print Layout of " + (type.isEmpty() ? "the rule's document" : type) + ".");
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
