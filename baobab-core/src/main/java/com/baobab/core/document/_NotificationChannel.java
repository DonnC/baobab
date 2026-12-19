package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link NotificationChannel}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _NotificationChannel extends BaobabDocument {

    private String channelName;
    private String channelType;
    private String provider;
    private Boolean enabled;
    private Boolean isDefault;
    /** Sealed Secret value; read the plain value with {@code Baobab.secret(this, "secret")} and never return, log or store it. */
    private String secret;

    public String getSettings() { Object value = getData().get("settings"); return value == null ? null : value.toString(); }
    public void setSettings(String value) { putDataValue("settings", value); }
}
