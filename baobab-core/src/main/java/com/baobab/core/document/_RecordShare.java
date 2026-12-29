package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link RecordShare}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _RecordShare extends BaobabDocument {

    private String refType;
    private String refId;
    private String refName;
    private String recipientType;
    private String recipientId;
    private String recipientName;
    private String access;
    private java.time.Instant expiresAt;
    private String sharedBy;
    private String reason;
    private String relation;
}
