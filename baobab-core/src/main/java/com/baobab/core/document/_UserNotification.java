package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link UserNotification}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _UserNotification extends BaobabDocument {

    private String notification;
    private String title;
    private String actionUrl;
    private String referenceType;
    private String referenceName;
    private String category;
    private String priority;
    private Boolean read;
    private java.time.Instant readAt;
    private Boolean dismissed;
    /** {@code banner} when the notice also shows across the top of Desk; empty for the bell only. */
    private String display;
    /** When a banner stops showing. */
    private java.time.Instant showUntil;

    public String getMessage() { Object value = getData().get("message"); return value == null ? null : value.toString(); }
    public void setMessage(String value) { putDataValue("message", value); }
}
