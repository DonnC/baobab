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
    /** {@code banner} or {@code dialog} when the notice also shows in Desk; empty for the bell only. */
    private String display;
    /** When a banner or pop-up stops showing. */
    private java.time.Instant showUntil;
    /** A pop-up put off with Remind me later shows again from this time. */
    private java.time.Instant remindAt;
    /** A pop-up the person must confirm they have read; closing it is not enough. */
    private Boolean needsAcknowledgement;
    /** When the person confirmed they read it. */
    private java.time.Instant acknowledgedAt;
    /** The text of the pop-up's button, which opens {@code actionUrl}. */
    private String actionLabel;

    public String getMessage() { Object value = getData().get("message"); return value == null ? null : value.toString(); }
    public void setMessage(String value) { putDataValue("message", value); }
    /** A pop-up's formatted message, cleaned of anything but simple formatting; plain text stays in {@code message}. */
    public String getBody() { Object value = getData().get("body"); return value == null ? null : value.toString(); }
    public void setBody(String value) { putDataValue("body", value); }
}
