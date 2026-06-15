package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _WorkflowAction extends BaobabDocument {

    private String referenceDoctype;
    private String referenceId;
    private String currentState;
    private String nextState;
    private String action;
    private String completedBy;
}
