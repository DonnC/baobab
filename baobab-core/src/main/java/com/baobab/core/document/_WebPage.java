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
    private String pageType;
    private Boolean enabled;
    private Boolean isPublic;

    public String getIcon() {
        return readDataValue("icon", String.class);
    }

    public void setIcon(String icon) {
        putDataValue("icon", icon);
    }

    public String getComponentName() {
        return readDataValue("component_name", String.class);
    }

    public void setComponentName(String componentName) {
        putDataValue("component_name", componentName);
    }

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
}
