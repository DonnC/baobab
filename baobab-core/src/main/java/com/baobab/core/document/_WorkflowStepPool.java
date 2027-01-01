package com.baobab.core.document;

import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link WorkflowStepPool}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _WorkflowStepPool extends BaobabDocument {

    private String step;
    private String instance;
    private String referenceType;
    private String referenceName;
    private String state;
    private String poolKey;
    private String status;
    private Instant enteredAt;
    private Instant dueAt;
}
