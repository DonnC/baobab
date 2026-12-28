package com.baobab.server.notification;

import com.baobab.core.batch.BaobabBatchSource;
import com.baobab.core.batch.BatchOutcome;
import com.baobab.core.batch.BatchPage;
import com.baobab.core.notification.NotificationRequest;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.utils.BaobabJsonUtils;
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

    /** Writes this page's deliveries; after the last page the notification's status settles. */
    public BatchOutcome deliver(BatchPage page) {
        Map<String, Object> args = page.arguments();
        String notification = String.valueOf(args.get("notification"));
        List<ResolvedRecipient> people = page.items(ResolvedRecipient.class);
        NotificationRequest request = BaobabJsonUtils.convert(args.get("request"), NotificationRequest.class);
        notifications.deliverPage(notification, request, people);
        if (page.last()) notifications.audienceWritten(notification);
        return BatchOutcome.done(people.size());
    }

    /** The role ids, stored as text, back as the ids the database compares. */
    private static List<Object> roles(Map<String, Object> arguments) {
        if (!(arguments.get("roles") instanceof List<?> list)) return List.of();
        return list.stream().map(id -> {
            try {
                return (Object) java.util.UUID.fromString(String.valueOf(id));
            } catch (IllegalArgumentException notUuid) {
                return (Object) String.valueOf(id);
            }
        }).toList();
    }

    private static List<String> users(Map<String, Object> arguments) {
        if (!(arguments.get("users") instanceof List<?> list)) return List.of();
        return list.stream().map(String::valueOf).toList();
    }
}
