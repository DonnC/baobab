package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _BackgroundJob extends BaobabDocument {
    private String status;
    private String jobClass;
    private String methodName;
    private Integer progress;

    // Text fields are stored in additional_data, not in their own columns.
    public String getArgumentsJson() {
        return readDataValue("arguments_json", String.class);
    }

    public void setArgumentsJson(String argumentsJson) {
        putDataValue("arguments_json", argumentsJson);
    }

    public String getErrorLog() {
        return readDataValue("error_log", String.class);
    }

    public void setErrorLog(String errorLog) {
        putDataValue("error_log", errorLog);
    }
}
