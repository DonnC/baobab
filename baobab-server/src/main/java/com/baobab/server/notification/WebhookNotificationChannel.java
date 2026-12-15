package com.baobab.server.notification;

import com.baobab.core.notification.BaobabNotificationChannel;
import com.baobab.core.notification.ChannelMessage;
import com.baobab.core.notification.ChannelSettings;
import com.baobab.core.notification.DeliveryResult;
import com.baobab.core.notification.NotificationAddress;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Posts each notification as JSON to the channel's {@code url}. With a Secret, the body is signed:
 * {@code X-Baobab-Signature: sha256=<hex HMAC of the body>}. {@code X-Baobab-Delivery} stays the same across retries,
 * so receivers can drop repeats. Private and loopback addresses are refused unless the site allows them; redirects
 * are not followed. A 4xx answer other than 408 and 429 is final; anything else is retried.
 */
@Component
public class WebhookNotificationChannel implements BaobabNotificationChannel {
    private final OutboundHttp http;

    public WebhookNotificationChannel(OutboundHttp http) {
        this.http = http;
    }

    @Override public String type() { return "webhook"; }
    @Override public String provider() { return "http"; }
    @Override public String label() { return "Signed HTTP"; }
    @Override public String settingsExample() {
        return """
                {
                  "url": "https://example.com/hooks/baobab"
                }""";
    }
    @Override public NotificationAddress address() { return NotificationAddress.NONE; }
    @Override public boolean html() { return true; }

    @Override
    public DeliveryResult send(ChannelMessage message, ChannelSettings settings) throws Exception {
        URI url = http.destination(settings.required("url"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("delivery_id", message.deliveryId());
        payload.put("notification", message.notification());
        payload.put("event", message.event());
        payload.put("subject", message.subject());
        payload.put("body", message.body());
        payload.put("text", message.text());
        payload.put("link", message.actionUrl());
        if (message.referenceType() != null)
            payload.put("document", Map.of("type", message.referenceType(), "name", String.valueOf(message.referenceName())));
        payload.put("priority", message.priority());
        payload.put("workspace", message.tenant());
        payload.put("data", message.data());
        payload.put("sent_at", Instant.now().toString());
        String body = BaobabJsonUtils.toJson(payload);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("User-Agent", "Baobab-Notifications");
        headers.put("X-Baobab-Delivery", message.deliveryId());
        if (message.event() != null) headers.put("X-Baobab-Event", message.event());
        if (settings.secret() != null && !settings.secret().isBlank()) headers.put("X-Baobab-Signature", "sha256=" + sign(settings.secret(), body));
        return DeliveryResult.sent(http.send("POST", url, headers, body).header("X-Request-Id"));
    }

    static String sign(String secret, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }
}
