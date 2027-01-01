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
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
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

    /** Workspace printouts by notification, for its other deliveries: at most 64 MB, for 10 minutes. */
    private final Cache<String, byte[]> workspacePdfs = Caffeine.newBuilder()
            .maximumWeight(64L * 1024 * 1024).weigher((String key, byte[] pdf) -> pdf.length)
            .expireAfterWrite(Duration.ofMinutes(10)).build();

    NotificationPrintouts(ObjectProvider<BaobabPrinting> printing, BaobabSecurityService security) {
        this.printing = printing;
        this.security = security;
    }

    /** The files to attach, or why the printout asked for was left out ({@code leftOut} is null when nothing was asked). */
    record Printout(List<ChannelAttachment> files, String leftOut) {
        static final Printout NONE = new Printout(List.of(), null);
        static Printout without(String reason) { return new Printout(List.of(), reason); }
    }

    List<ChannelAttachment> attachments(Notification notification, ResolvedRecipient person, Map<String, Object> data) {
        return printout(notification, person, data).files();
    }

    Printout printout(Notification notification, ResolvedRecipient person, Map<String, Object> data) {
        if (!data.containsKey(ChannelAttachment.PRINTOUT) || notification.getReferenceType() == null || notification.getReferenceName() == null) {
            return Printout.NONE;
        }
        BaobabPrinting printer = printing.getIfAvailable();
        if (printer == null) return Printout.without("printing is not installed on this server");
        if (ChannelAttachment.WORKSPACE.equals(text(data.get(ChannelAttachment.PRINTOUT_AS)))) {
            return asWorkspace(printer, notification, text(data.get(ChannelAttachment.PRINTOUT)));
        }
        String as = person.user() != null && person.email() != null ? person.email() : text(data.get(ChannelAttachment.PRINTOUT_BY));
        if (as == null) return Printout.without("nobody who may read the record sent it");
        String tenant = TenantContext.requireTenantId();
        String layout = text(data.get(ChannelAttachment.PRINTOUT));
        String type = notification.getReferenceType();
        String name = notification.getReferenceName();
        try {
            Set<String> roles = Set.copyOf(security.resolveSnapshot(tenant, as, false).roles());
            byte[] pdf = TenantContext.callAs(new TenantExecution(tenant, as, roles, false), () -> printer.pdf(type, name, layout));
            if (pdf.length > ChannelAttachment.MAX_BYTES) {
                log.info("Printout of {} {} for {} is {} bytes, over the attachment limit; sent without it", type, name, as, pdf.length);
                return Printout.without("the PDF is " + (pdf.length / (1024 * 1024)) + " MB, over the " + (ChannelAttachment.MAX_BYTES / (1024 * 1024)) + " MB attachment limit");
            }
            return new Printout(List.of(new ChannelAttachment(printer.fileName(type, name), "application/pdf", pdf)), null);
        } catch (BaobabPrintException failed) {
            if (failed.getReason() == BaobabPrintException.Reason.BUSY) {
                throw new BaobabNotificationException(BaobabNotificationException.Reason.SEND_FAILED, "The printout is busy; trying again.", failed);
            }
            log.info("Printout of {} {} for {} left out: {}", type, name, as, failed.getMessage());
            return Printout.without("it could not be printed (" + failed.getMessage() + ")");
        } catch (RuntimeException notReadable) {
            // Not found, not allowed or no such layout: the message still goes, with its link.
            log.info("Printout of {} {} for {} left out: {}", type, name, as, notReadable.getMessage());
            return Printout.without("this person may not see the record, or its layout is missing");
        }
    }

    /**
     * One complete PDF for every recipient of the notification, printed with the workspace's own access: the rule's
     * author chose this, and only someone with Notification Rule's send_full_printouts right may. Made once per
     * notification and kept a short while for its other deliveries; passwords and secrets never print.
     */
    private Printout asWorkspace(BaobabPrinting printer, Notification notification, String layout) {
        String type = notification.getReferenceType();
        String name = notification.getReferenceName();
        String tenant = TenantContext.requireTenantId();
        try {
            byte[] pdf = workspacePdfs.get(tenant + "/" + notification.getName(),
                    key -> TenantContext.callAs(TenantContext.system(tenant), () -> printer.pdf(type, name, layout)));
            if (pdf.length > ChannelAttachment.MAX_BYTES) {
                return Printout.without("the PDF is " + (pdf.length / (1024 * 1024)) + " MB, over the " + (ChannelAttachment.MAX_BYTES / (1024 * 1024)) + " MB attachment limit");
            }
            return new Printout(List.of(new ChannelAttachment(printer.fileName(type, name), "application/pdf", pdf)), null);
        } catch (BaobabPrintException failed) {
            if (failed.getReason() == BaobabPrintException.Reason.BUSY) {
                throw new BaobabNotificationException(BaobabNotificationException.Reason.SEND_FAILED, "The printout is busy; trying again.", failed);
            }
            log.info("Printout of {} {} left out: {}", type, name, failed.getMessage());
            return Printout.without("it could not be printed (" + failed.getMessage() + ")");
        } catch (RuntimeException missing) {
            log.info("Printout of {} {} left out: {}", type, name, missing.getMessage());
            return Printout.without("the record or its layout is missing");
        }
    }

    private static String text(Object value) {
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value).trim();
    }
}
