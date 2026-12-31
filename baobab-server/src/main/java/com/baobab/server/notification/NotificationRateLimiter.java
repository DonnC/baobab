package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.limit.BaobabLimits;
import java.time.Duration;
import org.springframework.stereotype.Component;

/** Sends per person per minute through the REST API, counted on every server of the site. */
@Component
public class NotificationRateLimiter {
    private final BaobabNotificationProperties properties;
    private final BaobabLimits limits;

    public NotificationRateLimiter(BaobabNotificationProperties properties, BaobabLimits limits) {
        this.properties = properties;
        this.limits = limits;
    }

    public void acquire(String tenant, String user) {
        int limit = properties.getRateLimitPerMinute();
        if (limit <= 0) return;
        if (!limits.rate("baobab.notifications.send", limit, Duration.ofMinutes(1)).siteWide()
                .hit(tenant.length() + ":" + tenant + "/" + user).allowed()) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.RATE_LIMITED,
                    "You can send " + limit + " notifications a minute. Try again shortly.");
        }
    }
}
