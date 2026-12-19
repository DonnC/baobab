package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Sends per user per minute through the REST API, on this server. */
@Component
public class NotificationRateLimiter {
    private final BaobabNotificationProperties properties;
    private final Map<String, Deque<Long>> sends = new ConcurrentHashMap<>();

    public NotificationRateLimiter(BaobabNotificationProperties properties) {
        this.properties = properties;
    }

    public void acquire(String tenant, String user) {
        int limit = properties.getRateLimitPerMinute();
        if (limit <= 0) return;
        long now = System.currentTimeMillis();
        Deque<Long> times = sends.computeIfAbsent(tenant + "\u0000" + user, key -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && times.peekFirst() < now - 60_000) times.pollFirst();
            if (times.size() >= limit)
                throw new BaobabNotificationException(BaobabNotificationException.Reason.RATE_LIMITED,
                        "You can send " + limit + " notifications a minute. Try again shortly.");
            times.addLast(now);
        }
        if (sends.size() > 10_000) sends.entrySet().removeIf(entry -> entry.getValue().isEmpty());
    }
}
