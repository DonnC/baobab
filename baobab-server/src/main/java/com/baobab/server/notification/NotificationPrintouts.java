package com.baobab.server.notification;

import com.baobab.core.document.Notification;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.exception.BaobabPrintException;
import com.baobab.core.notification.ChannelAttachment;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.print.BaobabPrinting;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Makes the record's PDF for one recipient when a notification asks for its printout. A person gets it as they may see
 * the record, with their own record limits and field rules; someone who may not read it gets the message without it. An
 * outside address gets it as the person who sent it, and only when that person may share the record.
 */
@Slf4j
@Component
class NotificationPrintouts {

    private final ObjectProvider<BaobabPrinting> printing;
    private final BaobabSecurityService security;

    NotificationPrintouts(ObjectProvider<BaobabPrinting> printing, BaobabSecurityService security) {
        this.printing = printing;
        this.security = security;
    }

    List<ChannelAttachment> attachments(Notification notification, ResolvedRecipient person, Map<String, Object> data) {
        if (!data.containsKey(ChannelAttachment.PRINTOUT) || notification.getReferenceType() == null || notification.getReferenceName() == null) {
            return List.of();
        }
        BaobabPrinting printer = printing.getIfAvailable();
        if (printer == null) return List.of();
        String as = person.user() != null && person.email() != null ? person.email() : text(data.get(ChannelAttachment.PRINTOUT_BY));
        if (as == null) return List.of();
        String tenant = TenantContext.requireTenantId();
        String layout = text(data.get(ChannelAttachment.PRINTOUT));
        String type = notification.getReferenceType();
        String name = notification.getReferenceName();
        try {
            Set<String> roles = Set.copyOf(security.resolveSnapshot(tenant, as, false).roles());
            byte[] pdf = TenantContext.callAs(new TenantExecution(tenant, as, roles, false), () -> printer.pdf(type, name, layout));
            if (pdf.length > ChannelAttachment.MAX_BYTES) {
                log.info("Printout of {} {} for {} is {} bytes, over the attachment limit; sent without it", type, name, as, pdf.length);
                return List.of();
            }
            return List.of(new ChannelAttachment(printer.fileName(type, name), "application/pdf", pdf));
        } catch (BaobabPrintException failed) {
            if (failed.getReason() == BaobabPrintException.Reason.BUSY) {
                throw new BaobabNotificationException(BaobabNotificationException.Reason.SEND_FAILED, "The printout is busy; trying again.", failed);
            }
            log.info("Printout of {} {} for {} left out: {}", type, name, as, failed.getMessage());
            return List.of();
        } catch (RuntimeException notReadable) {
            // Not found, not allowed or no such layout: the message still goes, with its link.
            log.info("Printout of {} {} for {} left out: {}", type, name, as, notReadable.getMessage());
            return List.of();
        }
    }

    private static String text(Object value) {
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value).trim();
    }
}
