package com.baobab.server.notification;

import com.baobab.core.notification.NotificationAddress;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** Email through an HTTP email API, such as Mailtrap's or another provider's send endpoint. See {@link HttpGatewayChannel}. */
@Component
public class EmailHttpChannel extends HttpGatewayChannel {
    public EmailHttpChannel(OutboundHttp http, BaobabJsonUtils json) { super(http, json); }

    @Override public String type() { return "email"; }
    @Override public NotificationAddress address() { return NotificationAddress.EMAIL; }
    @Override public boolean html() { return true; }

    @Override
    protected Map<String, Object> defaultBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", "{{ from }}");
        body.put("to", "{{ to }}");
        body.put("subject", "{{ subject }}");
        body.put("text", "{{ text }}");
        body.put("html", "{{ html }}");
        return body;
    }
}
