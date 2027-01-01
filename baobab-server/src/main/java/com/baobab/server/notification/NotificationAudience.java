package com.baobab.server.notification;

import com.baobab.core.batch.BaobabBatchSource;
import com.baobab.core.batch.BatchOutcome;
import com.baobab.core.batch.BatchPage;
import com.baobab.core.notification.NotificationRequest;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.utils.BaobabJsonUtils;
import java.util.UUID;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * The workspace users of a large notification audience (its roles and named people, each once): read a page at a time in email order, and their
 * deliveries written per page by {@link NotificationService}. The batch keeps where it got to, so a restart carries
 * on from the next page; the notification's status settles once the last page is written.
 */
@Component(NotificationAudience.BEAN)
public class NotificationAudience implements BaobabBatchSource {
    static final String BEAN = "baobabNotificationAudience";

    private final NotificationRecipients recipients;
    private final NotificationService notifications;

    NotificationAudience(NotificationRecipients recipients, @Lazy NotificationService notifications) {
        this.recipients = recipients;
        this.notifications = notifications;
    }

    @Override
    public Slice next(Map<String, Object> arguments, String after, int size) {
        NotificationRecipients.Members page = recipients.members(roles(arguments), users(arguments), after, size);
        return new Slice(page.people(), page.more() ? page.last() : null);
    }

    @Override
    public long count(Map<String, Object> arguments) {
        return recipients.countMembers(roles(arguments), users(arguments));
    }

    /**
     * Writes this page's deliveries; after the last page the notification's status settles. A page that fails is tried
     * again (each person written once however often it runs); when the batch gives up, {@link #stopped} settles it.
     */
    public BatchOutcome deliver(BatchPage page) {
        Map<String, Object> args = page.arguments();
        String notification = String.valueOf(args.get("notification"));
        List<ResolvedRecipient> people = page.items(ResolvedRecipient.class);
        NotificationRequest request = BaobabJsonUtils.convert(args.get("request"), NotificationRequest.class);
        String sender = args.get("sender") == null ? null : String.valueOf(args.get("sender"));
        notifications.deliverPage(notification, request, people, sender);
        if (page.last()) notifications.audienceWritten(notification);
        return BatchOutcome.done(people.size());
    }

    /**
     * The batch gave up (a page, reading the people or counting them failed on every try): the notification settles on
     * what was written and says how many people it did not reach, and its staged addresses are removed.
     */
    public void stopped(Map<String, Object> arguments, String reason) {
        String notification = String.valueOf(arguments.get("notification"));
        notifications.audienceFailed(notification, reached(notification), reason);
    }

    private long reached(String notification) {
        try {
            return notifications.peopleWritten(notification);
        } catch (RuntimeException unknown) {
            return 0;
        }
    }

    /** The role ids, stored as text, back as the ids the database compares. */
    private static List<Object> roles(Map<String, Object> arguments) {
        if (!(arguments.get("roles") instanceof List<?> list)) return List.of();
        return list.stream().map(id -> {
            try {
                return (Object) UUID.fromString(String.valueOf(id));
            } catch (IllegalArgumentException notUuid) {
                return (Object) String.valueOf(id);
            }
        }).toList();
    }

    /** The named people: staged in the database for this notification, or (from before staging) listed in the job. */
    private static NotificationRecipients.Named users(Map<String, Object> arguments) {
        if (Boolean.TRUE.equals(arguments.get("staged"))) return NotificationRecipients.Named.stagedFor(String.valueOf(arguments.get("notification")));
        if (!(arguments.get("users") instanceof List<?> list)) return NotificationRecipients.Named.of(List.of());
        return NotificationRecipients.Named.of(list.stream().map(String::valueOf).toList());
    }
}
