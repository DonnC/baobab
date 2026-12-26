package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link WorkflowDelegation}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _WorkflowDelegation extends BaobabDocument {

    private String title;
    private String delegator;
    private String delegate;
    private java.time.LocalDate startsOn;
    private java.time.LocalDate endsOn;
    private String documentType;
    private String reason;
    private Boolean enabled;
}
