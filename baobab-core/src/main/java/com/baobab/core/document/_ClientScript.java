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
    private String script;
    private Boolean enabled;
    private String scriptVersion;
    private Map<String, Object> metadata;
}
