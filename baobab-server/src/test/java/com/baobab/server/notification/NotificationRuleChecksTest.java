package com.baobab.server.notification;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.notification.ChannelAttachment;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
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
        NotificationRuleChecks checks = new NotificationRuleChecks(mock(DocumentService.class), security);
        BaobabDocument rule = new com.baobab.core.document.NotificationRule();
        rule.setData(new java.util.HashMap<>(Map.of("document_type", "Task", "attach_printout", true, "printout_as", "The workspace")));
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

    private static HookContext context(BaobabDocument rule) {
        return HookContext.fromTenantContext(rule, null, HookEvent.BEFORE_SAVE, Map.of());
    }
}
