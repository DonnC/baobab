package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _WebPage extends BaobabDocument {

    private String title;
    private String module;
    private String routePath;
    private Boolean enabled;
    private Boolean isPublic;
    private String showIn;

    public String getTemplate() {
        return readDataValue("template", String.class);
    }

    public void setTemplate(String template) {
        putDataValue("template", template);
    }

    public String getScript() {
        return readDataValue("script", String.class);
    }

    public void setScript(String script) {
        putDataValue("script", script);
    }

    public String getStyles() {
        return readDataValue("styles", String.class);
    }

    public void setStyles(String styles) {
        putDataValue("styles", styles);
    }

    public String getShippedFingerprint() {
        return readDataValue("shipped_fingerprint", String.class);
    }

    public void setShippedFingerprint(String shippedFingerprint) {
        putDataValue("shipped_fingerprint", shippedFingerprint);
    }
}
