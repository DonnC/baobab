package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link WorkflowStep}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _WorkflowStep extends BaobabDocument {

    private String instance;
    private String referenceType;
    private String referenceName;
    private String state;
    private Integer round;
    private Integer revision;
    private String status;
    private String outcome;
    private java.time.Instant enteredAt;
    private java.time.Instant dueAt;
    private java.time.Instant closedAt;

    public String getSnapshot() {
        return readDataValue("snapshot", String.class);
    }

    public void setSnapshot(String snapshot) {
        putDataValue("snapshot", snapshot);
    }
}
