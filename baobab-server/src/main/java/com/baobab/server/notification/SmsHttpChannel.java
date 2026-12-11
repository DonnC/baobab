package com.baobab.server.notification;

import com.baobab.core.notification.NotificationAddress;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.stereotype.Component;

/** SMS through an HTTP gateway. See {@link HttpGatewayChannel}. */
@Component
public class SmsHttpChannel extends HttpGatewayChannel {
    public SmsHttpChannel(OutboundHttp http, BaobabJsonUtils json) { super(http, json); }

    @Override public String typeLabel() { return "SMS"; }
    @Override public String type() { return "sms"; }
    @Override public NotificationAddress address() { return NotificationAddress.PHONE; }
}
