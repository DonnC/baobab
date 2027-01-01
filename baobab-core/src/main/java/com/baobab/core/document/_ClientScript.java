package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.util.Map;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _ClientScript extends BaobabDocument {

    private String documentType;
    private Boolean enabled;
    private String scriptVersion;

    public String getScript() {
        return readDataValue("script", String.class);
    }

    public void setScript(String script) {
        putDataValue("script", script);
    }

    public String getApprovedScript() {
        return readDataValue("approved_script", String.class);
    }

    public void setApprovedScript(String approvedScript) {
        putDataValue("approved_script", approvedScript);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getMetadata() {
        Object value = getData().get("metadata");
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    public void setMetadata(Map<String, Object> metadata) {
        putDataValue("metadata", metadata);
    }
}
