package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link NotificationDelivery}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _NotificationDelivery extends BaobabDocument {

    private String notification;
    private String channelType;
    private String channel;
    private String recipient;
    private String address;
    private String subject;
    private String status;
    private Integer attempts;
    private java.time.Instant nextAttemptAt;
    private java.time.Instant leaseUntil;
    private java.time.Instant sentAt;
    private String providerMessageId;

    public String getBody() { Object value = getData().get("body"); return value == null ? null : value.toString(); }
    public void setBody(String value) { putDataValue("body", value); }
    public String getTextBody() { Object value = getData().get("text_body"); return value == null ? null : value.toString(); }
    public void setTextBody(String value) { putDataValue("text_body", value); }
    public String getLastError() { Object value = getData().get("last_error"); return value == null ? null : value.toString(); }
    public void setLastError(String value) { putDataValue("last_error", value); }
}
