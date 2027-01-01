package com.baobab.core.document;

import java.time.LocalDate;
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
    private LocalDate startsOn;
    private LocalDate endsOn;
    private String documentType;
    private String reason;
    private Boolean enabled;
}
