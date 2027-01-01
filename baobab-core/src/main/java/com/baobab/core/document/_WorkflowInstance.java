package com.baobab.core.document;

import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link WorkflowInstance}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _WorkflowInstance extends BaobabDocument {

    private String referenceType;
    private String referenceId;
    private String referenceName;
    private String workflow;
    private String workflowName;
    private Integer workflowVersion;
    private String state;
    private String stateKind;
    private String status;
    private String outcome;
    private Integer round;
    private Integer revision;
    private String currentStep;
    private String maker;
    private String returnTo;
    private Instant startedAt;
    private Instant finishedAt;

    public String getMaterialSnapshot() {
        return readDataValue("material_snapshot", String.class);
    }

    public void setMaterialSnapshot(String materialSnapshot) {
        putDataValue("material_snapshot", materialSnapshot);
    }
}
