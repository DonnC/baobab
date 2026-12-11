package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link NotificationTemplate}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _NotificationTemplate extends BaobabDocument {

    private String templateName;
    private String event;
    private String channelType;
    private String engine;
    private Boolean enabled;
    private String subject;

    public String getBody() { Object value = getData().get("body"); return value == null ? null : value.toString(); }
    public void setBody(String value) { putDataValue("body", value); }
    public String getTextBody() { Object value = getData().get("text_body"); return value == null ? null : value.toString(); }
    public void setTextBody(String value) { putDataValue("text_body", value); }
}
