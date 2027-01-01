package com.baobab.core.document;

import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link Notification}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Notification extends BaobabDocument {

    private String event;
    private String subject;
    private String channels;
    private String actionUrl;
    private String referenceType;
    private String referenceName;
    private String priority;
    private String dedupeKey;
    private Instant sendAt;
    private String status;
    private String source;

    public String getBody() { Object value = getData().get("body"); return value == null ? null : value.toString(); }
    public void setBody(String value) { putDataValue("body", value); }
    public String getRecipients() { Object value = getData().get("recipients"); return value == null ? null : value.toString(); }
    public void setRecipients(String value) { putDataValue("recipients", value); }
    public String getDataJson() { Object value = getData().get("data_json"); return value == null ? null : value.toString(); }
    public void setDataJson(String value) { putDataValue("data_json", value); }
}
