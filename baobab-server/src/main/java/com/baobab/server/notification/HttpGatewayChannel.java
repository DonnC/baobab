package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.BaobabNotificationChannel;
import com.baobab.core.notification.ChannelMessage;
import com.baobab.core.notification.ChannelSettings;
import com.baobab.core.notification.DeliveryResult;
import com.baobab.core.utils.BaobabJsonUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A generic HTTP gateway: one request per delivery to an email, SMS or WhatsApp API, described by settings instead of
 * code. Settings:
 * <ul>
 *   <li>{@code url}: the endpoint; may use placeholders, URL-encoded.</li>
 *   <li>{@code method}: {@code POST} (default) or {@code PUT}.</li>
 *   <li>{@code format}: {@code json} (default) or {@code form}.</li>
 *   <li>{@code body}: a JSON object whose string values use placeholders such as {@code {{ to }}}; a value that comes
 *       out empty is left out. Without it, {@code to}, {@code subject}, {@code text} (and {@code html} for email).</li>
 *   <li>{@code auth}: {@code bearer} (default when there is a Secret), {@code basic} (with {@code username}),
 *       {@code header} (with {@code auth_header}) or {@code none}. The Secret is the token or password.</li>
 *   <li>{@code headers}: extra fixed headers; {@code message_id}: dotted path of the provider's id in the answer.</li>
 *   <li>{@code from}, {@code from_name}: values for the {@code {{ from }}} and {@code {{ from_name }}} placeholders.</li>
 * </ul>
 * Placeholders: {@code to}, {@code subject}, {@code text}, {@code html}, {@code from}, {@code from_name}, {@code event},
 * {@code link}, {@code notification}, {@code delivery_id}.
 */
public abstract class HttpGatewayChannel implements BaobabNotificationChannel {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-z_]+)\\s*}}");

    private final OutboundHttp http;
    private final BaobabJsonUtils json;

    protected HttpGatewayChannel(OutboundHttp http, BaobabJsonUtils json) {
        this.http = http;
        this.json = json;
    }

    @Override public String provider() { return "http"; }
    @Override public String label() { return "HTTP gateway"; }
    @Override public String settingsExample() {
        Map<String, Object> example = new java.util.LinkedHashMap<>();
        example.put("url", "https://api.example.com/send");
        example.put("auth", "bearer");
        example.put("body", defaultBody());
        return BaobabJsonUtils.toPrettyJson(example);
    }

    @Override
    public DeliveryResult send(ChannelMessage message, ChannelSettings settings) throws Exception {
        Map<String, String> values = placeholders(message, settings);
        URI url = http.destination(fill(settings.required("url"), values, value -> URLEncoder.encode(value, StandardCharsets.UTF_8)));
        String method = settings.text("method", "POST").toUpperCase();
        if (!method.equals("POST") && !method.equals("PUT"))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS, "method must be POST or PUT.");
        boolean form = "form".equalsIgnoreCase(settings.text("format", "json"));
        Object body = fillNode(settings.values().containsKey("body") ? settings.values().get("body") : defaultBody(), values);
        if (!(body instanceof Map<?, ?> fields))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS, "body must be a JSON object.");
        String payload = form ? formEncode(fields) : BaobabJsonUtils.toJson(fields);

        HttpRequest.Builder request = HttpRequest.newBuilder(url).timeout(http.timeout())
                .header("Content-Type", form ? "application/x-www-form-urlencoded" : "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", "Baobab-Notifications")
                .method(method, HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
        authorize(request, settings);
        if (settings.values().get("headers") instanceof Map<?, ?> headers)
            headers.forEach((name, value) -> { if (name != null && value != null) request.header(name.toString(), value.toString()); });
        HttpResponse<String> response = http.send(request.build());
        return DeliveryResult.sent(messageId(response.body(), settings.text("message_id")));
    }

    /** The body when the channel gives none. */
    protected Map<String, Object> defaultBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("to", "{{ to }}");
        body.put("text", "{{ text }}");
        return body;
    }

    private static Map<String, String> placeholders(ChannelMessage message, ChannelSettings settings) {
        Map<String, String> values = new HashMap<>();
        values.put("to", message.address());
        values.put("subject", message.subject());
        values.put("text", message.text());
        values.put("html", message.body());
        values.put("from", settings.text("from"));
        values.put("from_name", settings.text("from_name"));
        values.put("event", message.event());
        values.put("link", message.actionUrl());
        values.put("notification", message.notification());
        values.put("delivery_id", message.deliveryId());
        return values;
    }

    private static void authorize(HttpRequest.Builder request, ChannelSettings settings) {
        String secret = settings.secret();
        String auth = settings.text("auth", secret == null || secret.isBlank() ? "none" : "bearer").toLowerCase();
        if (auth.equals("none")) return;
        if (secret == null || secret.isBlank())
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS, "auth " + auth + " needs the Secret.");
        switch (auth) {
            case "bearer" -> request.header("Authorization", "Bearer " + secret);
            case "basic" -> request.header("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString((settings.required("username") + ":" + secret).getBytes(StandardCharsets.UTF_8)));
            case "header" -> request.header(settings.required("auth_header"), secret);
            default -> throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS,
                    "auth must be bearer, basic, header or none.");
        }
    }

    static String fill(String template, Map<String, String> values, UnaryOperator<String> encode) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String value = values.get(matcher.group(1));
            matcher.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : encode.apply(value)));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** Fills placeholders in string values and leaves out values that come out empty. */
    static Object fillNode(Object node, Map<String, String> values) {
        if (node instanceof String text) {
            String filled = fill(text, values, UnaryOperator.identity());
            return filled.isEmpty() ? null : filled;
        }
        if (node instanceof Map<?, ?> map) {
            Map<String, Object> filled = new LinkedHashMap<>();
            map.forEach((key, value) -> {
                Object result = fillNode(value, values);
                if (result != null) filled.put(String.valueOf(key), result);
            });
            return filled.isEmpty() ? null : filled;
        }
        if (node instanceof List<?> list) {
            List<Object> filled = new ArrayList<>();
            for (Object item : list) {
                Object result = fillNode(item, values);
                if (result != null) filled.add(result);
            }
            return filled.isEmpty() ? null : filled;
        }
        return node;
    }

    private static String formEncode(Map<?, ?> fields) {
        StringJoiner joined = new StringJoiner("&");
        fields.forEach((key, value) -> joined.add(URLEncoder.encode(String.valueOf(key), StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(value instanceof String ? (String) value : BaobabJsonUtils.toJson(value), StandardCharsets.UTF_8)));
        return joined.toString();
    }

    String messageId(String answer, String path) {
        if (path == null || answer == null || answer.isBlank()) return null;
        Object node;
        try {
            node = json.read(answer, Object.class);
        } catch (RuntimeException notJson) {
            return null;
        }
        for (String part : path.split("\\.")) {
            if (node instanceof Map<?, ?> map) node = map.get(part);
            else if (node instanceof List<?> list && part.matches("\\d+") && Integer.parseInt(part) < list.size()) node = list.get(Integer.parseInt(part));
            else return null;
        }
        return node == null ? null : node.toString();
    }
}
