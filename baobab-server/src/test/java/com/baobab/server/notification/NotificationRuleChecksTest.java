package com.baobab.server.notification;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.NotificationRule;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.ChannelAttachment;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationRuleChecksTest {

    @Test
    @SuppressWarnings("unchecked")
    void printingAsTheWorkspaceNeedsTheSendFullPrintoutsRight() {
        BaobabSecurityService security = mock(BaobabSecurityService.class);
        NotificationRuleChecks checks = new NotificationRuleChecks(mock(DocumentService.class), security,
                mock(BResourceRegistry.class));
        BaobabDocument rule = new NotificationRule();
        rule.setData(new HashMap<>(Map.of("document_type", "Task", "attach_printout", true, "printout_as", "The workspace")));
        TenantExecution clerk = new TenantExecution("default", "clerk@example.com", Set.of("Clerk"), false);

        when(security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION_RULE, ChannelAttachment.SEND_FULL_PRINTOUTS)).thenReturn(false);
        assertThatThrownBy(() -> TenantContext.callAs(clerk, () -> { checks.beforeSave(context(rule)); return null; }))
                .isInstanceOf(BaobabPermissionDeniedException.class).hasMessageContaining("send full printouts");

        when(security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION_RULE, ChannelAttachment.SEND_FULL_PRINTOUTS)).thenReturn(true);
        assertThatCode(() -> TenantContext.callAs(clerk, () -> { checks.beforeSave(context(rule)); return null; })).doesNotThrowAnyException();

        rule.getData().put("printout_as", "Each recipient");
        when(security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION_RULE, ChannelAttachment.SEND_FULL_PRINTOUTS)).thenReturn(false);
        assertThatCode(() -> TenantContext.callAs(clerk, () -> { checks.beforeSave(context(rule)); return null; })).doesNotThrowAnyException();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSubjectOrMessageMayOnlyUseWhatARuleFillsIn() {
        BResourceRegistry registry = mock(BResourceRegistry.class);
        BResourceDefinition task = mock(BResourceDefinition.class);
        BFieldDefinition subject = mock(BFieldDefinition.class);
        when(subject.fieldname()).thenReturn("subject");
        when(subject.fieldtype()).thenReturn(BFieldType.DATA);
        when(task.fields()).thenReturn(List.of(subject));
        when(registry.find("Task")).thenReturn(Optional.of(task));
        NotificationRuleChecks checks = new NotificationRuleChecks(mock(DocumentService.class), mock(BaobabSecurityService.class), registry);
        BaobabDocument rule = new NotificationRule();
        TenantExecution admin = new TenantExecution("default", "admin@example.com", Set.of("Administrator"), false);

        rule.setData(new HashMap<>(Map.of("document_type", "Task",
                "subject", "{{ doc.subject }} for {{ recipient.full_name }}", "body", "Open {{ link }} ({{ doc.name }})")));
        assertThatCode(() -> TenantContext.callAs(admin, () -> { checks.beforeSave(context(rule)); return null; })).doesNotThrowAnyException();

        rule.getData().put("subject", "{{ nothing.here }}");
        assertThatThrownBy(() -> TenantContext.callAs(admin, () -> { checks.beforeSave(context(rule)); return null; }))
                .hasMessageContaining("{{ nothing.here }}");
        rule.getData().put("subject", "{{ doc.subjct }}");
        assertThatThrownBy(() -> TenantContext.callAs(admin, () -> { checks.beforeSave(context(rule)); return null; }))
                .hasMessageContaining("doc.subjct");
    }

    private static HookContext context(BaobabDocument rule) {
        return HookContext.fromTenantContext(rule, null, HookEvent.BEFORE_SAVE, Map.of());
    }
}
