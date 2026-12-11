package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _EmailLayout extends BaobabDocument {

    // The switch has a column; the footer and layout source are text kept in additional_data.
    private Boolean enabled;

    public String getFooter() { Object value = getData().get("footer"); return value == null ? null : value.toString(); }
    public void setFooter(String value) { putDataValue("footer", value); }

    public String getHtml() { Object value = getData().get("html"); return value == null ? null : value.toString(); }
    public void setHtml(String value) { putDataValue("html", value); }
}
