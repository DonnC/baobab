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
    private String argumentsJson;
    private Integer progress;
    private String errorLog;
}
