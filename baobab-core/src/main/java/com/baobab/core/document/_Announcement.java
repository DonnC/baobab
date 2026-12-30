package com.baobab.core.document;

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
    private String template;
    private java.time.Instant showFrom;
    private java.time.Instant showUntil;
    private String status;
    private java.time.Instant sentAt;
    private Integer reached;
    private String notification;

    public String getMessage() { Object value = getData().get("message"); return value == null ? null : value.toString(); }
    public void setMessage(String value) { putDataValue("message", value); }

    /** Who it goes to: {@code everyone}, {@code role:} and a role's name, or a person's email. */
    public List<String> getRecipients() {
        Object value = getData().get("recipients");
        if (value instanceof List<?> list) return list.stream().map(String::valueOf).map(String::trim).filter(text -> !text.isEmpty()).toList();
        if (value == null) return List.of();
        return java.util.Arrays.stream(value.toString().split("[\\n,]")).map(String::trim).filter(text -> !text.isEmpty()).toList();
    }
    public void setRecipients(List<String> value) { putDataValue("recipients", value); }
}
