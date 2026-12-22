package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link Workflow}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Workflow extends BaobabDocument {

    private String workflowName;
    private String documentType;
    private String app;
    private Integer workflowVersion;
    private String status;
    private String checksum;
    private String description;

    public String getDefinition() {
        return readDataValue("definition", String.class);
    }

    public void setDefinition(String definition) {
        putDataValue("definition", definition);
    }
}
