package com.baobab.server.notification;

import com.baobab.core.Baobab;
import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.document.Announcement;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.NotificationBuilder;
import com.baobab.core.notification.NotificationPriority;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SimpleTemplate;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Sends an Announcement as a notification that also shows as a banner or a pop-up, and withdraws it. The record keeps who it went
 * to and when, so the list of Announcements is the history.
 */
@Service
public class AnnouncementService extends DocumentService<Announcement> {
    /** A person, a role or everyone: how many {@code To} entries one announcement takes. Roles reach any number. */
    static final int MOST_RECIPIENTS = 200;
    /** Desk's page listing the signed-in person's announcements. */
    static final String ANNOUNCEMENTS_PAGE = "/desk/announcements";

    private final BaobabSecurityService security;
    private final NotificationRecipients audience;
    private final JdbcTemplate jdbc;
    private final BaobabDB db;

    public AnnouncementService(BaobabDB db, BResourceRegistry registry, BaobabSecurityService security,
                               NotificationRecipients audience, JdbcTemplate jdbc) {
        super(db, registry, Announcement.class);
        this.db = db;
        this.security = security;
        this.audience = audience;
        this.jdbc = jdbc;
    }

    /** Sends it now, or at Show from when that is later. Needs the send right on Notification. */
    @BaobabMethod
    public Map<String, Object> send(Announcement announcement, Map<String, Object> args) {
        requireSendRight();
        if (!Announcement.DRAFT.equals(statusOf(announcement)))
            throw new BaobabValidationException("This announcement was already sent. Duplicate it to send a changed one.");
        Instant now = Instant.now();
        Instant until = announcement.getShowUntil();
        Instant from = announcement.getShowFrom();
        if (until == null || !until.isAfter(now)) throw new BaobabValidationException("Show until must be in the future.");
        if (from != null && !until.isAfter(from)) throw new BaobabValidationException("Show until must be after Show from.");
        List<Recipient> to = recipients(announcement.getRecipients());
        boolean popUp = Announcement.POP_UP.equals(announcement.getShownAs());
        String label = text(announcement.getActionLabel()), link = text(announcement.getActionLink());
        if (popUp && !label.isEmpty() && (!link.startsWith("/") || link.startsWith("//")))
            throw new BaobabValidationException("Button opens must be a page inside Baobab, starting with /, such as /desk/documents/Policy/LEAVE-2027.");

        String message = announcement.getMessage() == null ? "" : Jsoup.clean(announcement.getMessage(), Safelist.basic());
        String plain = SimpleTemplate.plainText(message);
        NotificationBuilder notice = Baobab.notify(SystemEvents.ANNOUNCEMENT).to(to)
                .subject(announcement.getSubject()).text(plain.isBlank() ? announcement.getSubject() : plain)
                .priority(Announcement.WARNING.equals(announcement.getLevel()) ? NotificationPriority.HIGH : NotificationPriority.NORMAL)
                // People who receive it may not read Announcement records: their copy opens their Announcements page.
                .link(ANNOUNCEMENTS_PAGE)
                .data("subject", announcement.getSubject()).data("message", plain).data("level", announcement.getLevel())
                .source("announcement");
        if (popUp) {
            notice.dialog(until);
            if (Boolean.TRUE.equals(announcement.getNeedsAcknowledgement())) notice.acknowledge();
            if (!label.isEmpty()) notice.action(label, link);
        } else {
            notice.banner(until);
        }
        if (!message.isBlank()) notice.body(message);
        if (announcement.getTemplate() != null && !announcement.getTemplate().isBlank()) notice.template(announcement.getTemplate());
        if (from != null && from.isAfter(now)) notice.at(from);
        String sent = notice.send();

        long reached = audience.count(audience.audienceOf(to, null));
        announcement.setStatus(Announcement.SENT);
        announcement.setSentAt(now);
        announcement.setNotification(sent);
        announcement.setReached((int) Math.min(Integer.MAX_VALUE, reached));
        Baobab.asSystem(() -> save(announcement));
        return Map.of("notification", sent, "reached", reached);
    }

    /**
     * Stops it showing for everyone now; it stays in their bell. A send still waiting for its Show from time is
     * stopped too.
     */
    @BaobabMethod
    public Map<String, Object> withdraw(Announcement announcement, Map<String, Object> args) {
        requireSendRight();
        if (!Announcement.SENT.equals(statusOf(announcement))) throw new BaobabValidationException("Only a sent announcement can be withdrawn.");
        Instant now = Instant.now();
        String tenant = TenantContext.requireTenantId();
        int stopped = 0;
        if (announcement.getNotification() != null) {
            stopped = jdbc.update("UPDATE " + db.table(BaobabConstants.Resources.USER_NOTIFICATION)
                            + " SET show_until = ? WHERE tenant_id = ? AND notification = ? AND display IN (?, ?) AND show_until > ?",
                    java.sql.Timestamp.from(now), tenant, announcement.getNotification(), NotificationBuilder.BANNER, NotificationBuilder.DIALOG,
                    java.sql.Timestamp.from(now));
            // Copies written later (a scheduled send, or a large audience still being written) stop at once too.
            jdbc.update("UPDATE " + db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY)
                            + " SET status = ? WHERE tenant_id = ? AND notification = ? AND status IN (?, ?)",
                    com.baobab.core.notification.NotificationStatus.SKIPPED, tenant, announcement.getNotification(),
                    com.baobab.core.notification.NotificationStatus.QUEUED, com.baobab.core.notification.NotificationStatus.RETRYING);
        }
        announcement.setStatus(Announcement.WITHDRAWN);
        announcement.setShowUntil(now);
        Baobab.asSystem(() -> save(announcement));
        return Map.of("stopped", stopped);
    }

    private void requireSendRight() {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION, NotificationDocumentService.SEND))
            throw new BaobabPermissionDeniedException("Sending announcements needs the send right on Notification.");
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }

    private static String statusOf(Announcement announcement) {
        return announcement.getStatus() == null || announcement.getStatus().isBlank() ? Announcement.DRAFT : announcement.getStatus();
    }

    /** {@code everyone}, {@code role:} and a name, or an email, as the To picker gives them. */
    static List<Recipient> recipients(List<String> entries) {
        if (entries.isEmpty()) throw new BaobabValidationException("Choose who the announcement goes to.");
        if (entries.size() > MOST_RECIPIENTS)
            throw new BaobabValidationException("An announcement takes at most " + MOST_RECIPIENTS + " entries in To. Choose a role to reach more people.");
        return entries.stream().map(entry -> {
            if (Recipient.EVERYONE.equalsIgnoreCase(entry)) return Recipient.everyone();
            if (entry.startsWith(Recipient.ROLE + ":")) return Recipient.role(entry.substring(Recipient.ROLE.length() + 1).trim());
            return Recipient.user(entry);
        }).distinct().toList();
    }
}
