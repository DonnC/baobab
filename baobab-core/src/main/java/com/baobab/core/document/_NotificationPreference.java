package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link NotificationPreference}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _NotificationPreference extends BaobabDocument {

    private String event;
    private String channelType;
    private Boolean muted;

}
