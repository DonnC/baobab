package com.baobab.server.notification;

import com.baobab.core.notification.NotificationAddress;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.stereotype.Component;

/**
 * Messages to a phone number through an HTTP gateway. Whether the provider sends them as SMS, WhatsApp or anything
 * else is up to the provider and its settings. See {@link HttpGatewayChannel}.
 */
@Component
public class PhoneHttpChannel extends HttpGatewayChannel {
    public PhoneHttpChannel(OutboundHttp http, BaobabJsonUtils json) { super(http, json); }

    @Override public String typeLabel() { return "Phone"; }
    @Override public String type() { return NotificationChannels.PHONE; }
    @Override public NotificationAddress address() { return NotificationAddress.PHONE; }
}
