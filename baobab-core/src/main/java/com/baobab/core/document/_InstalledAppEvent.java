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
public abstract class _InstalledAppEvent extends BaobabDocument {

    private String eventKey;
    private String appId;
    private String artifactId;
    private String eventType;
    private String source;

    public Map<String, Object> getPreviousState() {
        return readMapDataValue("previous_state");
    }

    public void setPreviousState(Map<String, Object> previousState) {
        putDataValue("previous_state", previousState);
    }

    public Map<String, Object> getCurrentState() {
        return readMapDataValue("current_state");
    }

    public void setCurrentState(Map<String, Object> currentState) {
        putDataValue("current_state", currentState);
    }
}
