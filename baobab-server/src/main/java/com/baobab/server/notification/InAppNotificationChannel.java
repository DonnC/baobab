package com.baobab.server.notification;

import com.baobab.core.document.UserNotification;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.BaobabNotificationChannel;
import com.baobab.core.notification.ChannelMessage;
import com.baobab.core.notification.ChannelSettings;
import com.baobab.core.notification.DeliveryResult;
import com.baobab.core.notification.NotificationAddress;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * The Desk inbox. Each delivery becomes a User Notification owned by its recipient, and a realtime hint (the item's
 * id only) tells their open Desk to refetch; the content is never broadcast.
 */
@Component
public class InAppNotificationChannel implements BaobabNotificationChannel {
    private final UserNotificationService inbox;
    private final ObjectProvider<RealtimeService> realtime;

    public InAppNotificationChannel(UserNotificationService inbox, ObjectProvider<RealtimeService> realtime) {
        this.inbox = inbox;
        this.realtime = realtime;
    }

    @Override public String type() { return NotificationChannels.SYSTEM; }
    @Override public String provider() { return "baobab"; }
    @Override public String label() { return "Baobab"; }
    @Override public NotificationAddress address() { return NotificationAddress.USER; }

    @Override
    public DeliveryResult send(ChannelMessage message, ChannelSettings settings) {
        String user = message.recipient().user();
        if (user == null || user.isBlank())
            throw new BaobabNotificationException(BaobabNotificationException.Reason.NO_ADDRESS, "In-app notifications reach workspace users only.");
        UserNotification item = new UserNotification();
        item.setResourceType(BaobabConstants.Resources.USER_NOTIFICATION);
        item.setOwner(user);
        item.setNotification(message.notification());
        item.setTitle(truncate(message.subject() == null || message.subject().isBlank() ? message.text() : message.subject(), 200));
        item.setMessage(message.text());
        item.setActionUrl(message.actionUrl());
        item.setReferenceType(message.referenceType());
        item.setReferenceName(message.referenceName());
        item.setCategory(message.event() == null ? "notification" : message.event());
        item.setPriority(message.priority());
        item.setRead(false);
        item.setDismissed(false);
        // A banner also shows across the top of the person's Desk until they close it or its time passes.
        // A pop-up shows over Desk when they next open it; it may need them to confirm they read it.
        Object display = message.data().get(com.baobab.core.notification.NotificationBuilder.DISPLAY);
        if (com.baobab.core.notification.NotificationBuilder.BANNER.equals(display) || com.baobab.core.notification.NotificationBuilder.DIALOG.equals(display)) {
            item.setDisplay(display.toString());
            item.setShowUntil(com.baobab.core.utils.BaobabTimeUtils.toInstant(message.data().get(com.baobab.core.notification.NotificationBuilder.SHOW_UNTIL)));
        }
        if (com.baobab.core.notification.NotificationBuilder.DIALOG.equals(display))
            item.setNeedsAcknowledgement(Boolean.TRUE.equals(message.data().get(com.baobab.core.notification.NotificationBuilder.NEEDS_ACKNOWLEDGEMENT))
                    || "true".equals(String.valueOf(message.data().get(com.baobab.core.notification.NotificationBuilder.NEEDS_ACKNOWLEDGEMENT))));
        // The pop-up shows the formatted message; whatever sent it, only simple formatting is kept.
        if (com.baobab.core.notification.NotificationBuilder.DIALOG.equals(display) && message.body() != null && !message.body().isBlank())
            item.setBody(org.jsoup.Jsoup.clean(message.body(), org.jsoup.safety.Safelist.basic()));
        if (message.data().get(com.baobab.core.notification.NotificationBuilder.ACTION_LABEL) instanceof String label && !label.isBlank())
            item.setActionLabel(truncate(label, 80));
        UserNotification saved;
        try {
            saved = inbox.insert(BaobabConstants.Resources.USER_NOTIFICATION, item);
        } catch (org.springframework.dao.DuplicateKeyException alreadyThere) {
            // A send repeated after a crash: the person already has this notification (idx_inbox_once), so it counts as sent.
            return inbox.getList(BaobabConstants.Resources.USER_NOTIFICATION, java.util.List.of(
                            new com.baobab.core.persistence.FilterCriterion("notification", com.baobab.core.persistence.SqlFilterOperator.EQ, message.notification()),
                            new com.baobab.core.persistence.FilterCriterion("owner", com.baobab.core.persistence.SqlFilterOperator.EQ, user)), 1, 0)
                    .stream().findFirst().map(existing -> DeliveryResult.sent(existing.getName()))
                    .orElseThrow(() -> alreadyThere);
        }
        RealtimeService service = realtime.getIfAvailable();
        if (service != null) {
            service.publish(RealtimeDispatchRequest.builder().userId(user).category("notification")
                    .payload(Map.of("id", saved.getName())).build());
        }
        return DeliveryResult.sent(saved.getName());
    }

    private static String truncate(String text, int max) {
        if (text == null) return null;
        String line = text.strip().split("\\R", 2)[0];
        return line.length() <= max ? line : line.substring(0, max - 1) + "…";
    }
}
