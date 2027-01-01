package com.baobab.core.document;

import java.time.Instant;
import java.util.Arrays;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.util.List;

/** Generated-style base for {@link Announcement}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Announcement extends BaobabDocument {

    private String subject;
    private String level;
    /** {@code Banner} (the default) or {@code Pop-up}. */
    private String shownAs;
    /** A pop-up people must confirm with "I've read this". */
    private Boolean needsAcknowledgement;
    /** The pop-up's button text, and the Desk page it opens. */
    private String actionLabel;
    private String actionLink;
    private String template;
    private Instant showFrom;
    private Instant showUntil;
    private String status;
    private Instant sentAt;
    private Integer reached;
    /** How many people confirmed a pop-up that needs acknowledgement. */
    private Integer acknowledged;
    private String notification;

    public String getMessage() { Object value = getData().get("message"); return value == null ? null : value.toString(); }
    public void setMessage(String value) { putDataValue("message", value); }

    /** Who it goes to: {@code everyone}, {@code role:} and a role's name, or a person's email. */
    public List<String> getRecipients() {
        Object value = getData().get("recipients");
        if (value instanceof List<?> list) return list.stream().map(String::valueOf).map(String::trim).filter(text -> !text.isEmpty()).toList();
        if (value == null) return List.of();
        return Arrays.stream(value.toString().split("[\\n,]")).map(String::trim).filter(text -> !text.isEmpty()).toList();
    }
    public void setRecipients(List<String> value) { putDataValue("recipients", value); }
}
