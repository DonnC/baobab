package com.baobab.core.notification;

/** What a channel sends to. */
public enum NotificationAddress {
    /** A workspace user: in-app. */
    USER,
    /** An email address. */
    EMAIL,
    /** A phone number: the Phone type, sent as SMS, WhatsApp or otherwise by its provider. */
    PHONE,
    /** One destination for the whole notification, set on the channel: a webhook, a message queue. */
    NONE
}
