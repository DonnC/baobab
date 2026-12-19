package com.baobab.server.notification;

import com.baobab.core.notification.NotificationAddress;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.stereotype.Component;

/** WhatsApp through an HTTP gateway, such as a business messaging API. See {@link HttpGatewayChannel}. */
@Component
public class WhatsAppHttpChannel extends HttpGatewayChannel {
    public WhatsAppHttpChannel(OutboundHttp http, BaobabJsonUtils json) { super(http, json); }

    @Override public String typeLabel() { return "WhatsApp"; }
    @Override public String type() { return "whatsapp"; }
    @Override public NotificationAddress address() { return NotificationAddress.PHONE; }
}
