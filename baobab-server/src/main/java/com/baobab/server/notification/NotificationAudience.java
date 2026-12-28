package com.baobab.server.notification;

import com.baobab.core.batch.BaobabBatchSource;
import com.baobab.core.batch.BatchOutcome;
import com.baobab.core.batch.BatchPage;
import com.baobab.core.notification.NotificationRequest;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The people of a notification's roles, for a large audience: read a page at a time in email order, and their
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
        NotificationRecipients.Members page = recipients.roleMembers(roles(arguments), after, size);
        return new Slice(page.people(), page.more() ? page.last() : null);
    }

    @Override
    public long count(Map<String, Object> arguments) {
        return recipients.countRoleMembers(roles(arguments));
    }

    /** Writes this page's deliveries, leaving out people the notification already reached; settles it after the last. */
    public BatchOutcome deliver(BatchPage page) {
        Map<String, Object> args = page.arguments();
        String notification = String.valueOf(args.get("notification"));
        Set<String> skip = new HashSet<>();
        if (args.get("skip") instanceof List<?> emails) emails.forEach(email -> skip.add(String.valueOf(email)));
        List<ResolvedRecipient> people = page.items(ResolvedRecipient.class).stream()
                .filter(person -> person.email() == null || !skip.contains(person.email())).toList();
        NotificationRequest request = BaobabJsonUtils.convert(args.get("request"), NotificationRequest.class);
        int written = notifications.deliverPage(notification, request, people);
        if (page.last()) notifications.audienceWritten(notification);
        return BatchOutcome.of(people.size(), 0, page.items().size() - people.size());
    }

    private List<Object> roles(Map<String, Object> arguments) {
        Object names = arguments.get("roles");
        if (!(names instanceof List<?> list)) return List.of();
        return list.stream().map(name -> recipients.roleId(String.valueOf(name))).distinct().toList();
    }
}
