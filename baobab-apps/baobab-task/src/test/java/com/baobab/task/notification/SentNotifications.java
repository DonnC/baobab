package com.baobab.task.notification;

import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.NotificationOutcome;
import com.baobab.core.notification.NotificationRequest;
import java.util.List;

/** Keeps what the code under test sends. */
public final class SentNotifications {

    private SentNotifications() {}

    public static BaobabNotifications collecting(List<NotificationRequest> sent) {
        return new BaobabNotifications() {
            @Override
            public String send(NotificationRequest request) {
                sent.add(request);
                return "NTF-" + sent.size();
            }

            @Override
            public NotificationOutcome sendNow(NotificationRequest request) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
