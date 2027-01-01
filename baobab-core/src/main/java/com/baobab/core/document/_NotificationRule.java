package com.baobab.core.document;

import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link NotificationRule}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _NotificationRule extends BaobabDocument {

    private String ruleName;
    private String documentType;
    private String triggerType;
    private String field;
    private String changedTo;
    private Integer days;
    private String template;
    private String subject;
    private Boolean enabled;

    public String getConditions() { Object value = getData().get("conditions"); return value == null ? null : value.toString(); }
    public void setConditions(String value) { putDataValue("conditions", value); }
    public String getRecipients() { Object value = getData().get("recipients"); return value == null ? null : value.toString(); }
    public void setRecipients(String value) { putDataValue("recipients", value); }
    public String getBody() { Object value = getData().get("body"); return value == null ? null : value.toString(); }
    public void setBody(String value) { putDataValue("body", value); }
    /** Channel types to send through, such as {@code system} and {@code email}. */
    public List<String> getChannels() { return readStringListDataValue("channels"); }
    public void setChannels(List<String> value) { putDataValue("channels", value == null || value.isEmpty() ? null : value); }
}
