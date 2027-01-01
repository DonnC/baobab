package com.baobab.core.document;

import java.time.Instant;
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
    private Instant enteredAt;
    private Instant dueAt;
    private Instant closedAt;
    private Instant remindAt;
    private Instant remindedAt;
    private Instant overdueAt;
    private Instant heldSince;

    public String getSnapshot() {
        return readDataValue("snapshot", String.class);
    }

    public void setSnapshot(String snapshot) {
        putDataValue("snapshot", snapshot);
    }

    public String getHeldReason() {
        return readDataValue("held_reason", String.class);
    }

    public void setHeldReason(String heldReason) {
        putDataValue("held_reason", heldReason);
    }
}
