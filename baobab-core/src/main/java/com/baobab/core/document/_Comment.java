package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Comment extends BaobabDocument {

    private String commentType;
    private String referenceDoctype;
    private String referenceId;
    private String commentBy;

    public String getContent() {
        return readDataValue("content", String.class);
    }

    public void setContent(String content) {
        putDataValue("content", content);
    }
}
