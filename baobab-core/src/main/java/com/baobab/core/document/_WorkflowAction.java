package com.baobab.core.document;

import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _WorkflowAction extends BaobabDocument {

    private String referenceType;
    private String referenceId;
    private String currentState;
    private String nextState;
    private String action;
    private String completedBy;
    private String actedBy;
    private String referenceName;
    private String step;
    private Integer round;
    private Integer revision;
    private String decision;
    private String idempotencyKey;
    private Instant actedAt;

    public String getReason() {
        return readDataValue("reason", String.class);
    }

    public void setReason(String reason) {
        putDataValue("reason", reason);
    }
}
