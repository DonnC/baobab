package com.baobab.core.notification;

public enum NotificationPriority {
    LOW, NORMAL, HIGH;

    public String value() { return name().toLowerCase(); }
}
