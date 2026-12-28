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

    private static final java.util.regex.Pattern PLACEHOLDER =
            java.util.regex.Pattern.compile("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)*)\\s*}}");
    /** Values every record has besides its fields. */
    private static final java.util.Set<String> RECORD_VALUES =
            java.util.Set.of("name", "id", "owner", "created_at", "modified_at", "created_by", "modified_by");
    private static final java.util.Set<String> RECIPIENT_VALUES = java.util.Set.of("user", "email", "phone", "full_name");
    /** What a Report Schedule run adds for a Report sent rule. */
    public static final java.util.Set<String> REPORT_SENT_VALUES = java.util.Set.of("report", "schedule", "rows", "format");

    private final DocumentService<BaobabDocument> documents;
    private final com.baobab.core.security.BaobabSecurityService security;
    private final com.baobab.core.metadata.BResourceRegistry registry;

    NotificationRuleChecks(@Lazy DocumentService<BaobabDocument> documents, @Lazy com.baobab.core.security.BaobabSecurityService security,
            @Lazy com.baobab.core.metadata.BResourceRegistry registry) {
        this.documents = documents;
        this.security = security;
        this.registry = registry;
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
        String type = text(rule.fieldValue("document_type"));
        boolean reportSent = NotificationRuleService.REPORT_SENT.equals(text(rule.fieldValue("trigger_type")));
        placeholders("Subject", text(rule.fieldValue("subject")), type, reportSent);
        placeholders("Message", text(rule.fieldValue("body")), type, reportSent);
        String layout = text(rule.fieldValue("printout_layout"));
        if (layout.isEmpty()) return;
        BaobabDocument found = TenantContext.callAs(TenantContext.system(context.tenantId()),
                () -> documents.getDocument(BaobabConstants.Resources.PRINT_LAYOUT, layout).orElse(null));
        if (found == null || !Objects.equals(text(found.fieldValue("document_type")), type)) {
            throw new BaobabValidationException("Printout layout: choose a Print Layout of " + (type.isEmpty() ? "the rule's document" : type) + ".");
        }
    }

    /**
     * A rule's subject and message may only use what a rule fills in: the record's fields ({{ doc.field }}), its name
     * and dates, the recipient ({{ recipient.full_name }}), {{ link }} and {{ event }}. Anything else would send blank.
     */
    private void placeholders(String where, String source, String type, boolean reportSent) {
        if (source.isEmpty() || !source.contains("{{")) return;
        com.baobab.core.metadata.BResourceDefinition definition = type.isEmpty() ? null : registry.find(type).orElse(null);
        java.util.regex.Matcher found = PLACEHOLDER.matcher(source);
        while (found.find()) {
            String path = found.group(1);
            String[] parts = path.split("\\.");
            boolean known = switch (parts[0]) {
                case "link", "event" -> parts.length == 1;
                case "recipient" -> parts.length == 2 && RECIPIENT_VALUES.contains(parts[1]);
                case "data" -> reportSent && parts.length == 2 && REPORT_SENT_VALUES.contains(parts[1]);
                case "doc" -> parts.length == 2 && (RECORD_VALUES.contains(parts[1]) || definition == null
                        || definition.fields().stream().anyMatch(field -> field.fieldname().equals(parts[1])
                                && field.fieldtype() != com.baobab.core.metadata.BFieldType.SECRET));
                default -> false;
            };
            if (!known) {
                throw new BaobabValidationException(where + ": {{ " + path + " }} is not something a rule fills in. Use {{ doc.<field> }} "
                        + "with a field of " + (type.isEmpty() ? "the rule's document" : type)
                        + ", {{ doc.name }}, {{ recipient.full_name }}, {{ recipient.email }}, {{ link }} or {{ event }}"
                        + (reportSent ? ", or {{ data.report }}, {{ data.schedule }}, {{ data.rows }}, {{ data.format }}." : "."));
            }
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
