package com.baobab.core.workflow;

import com.baobab.core.document.BaobabDocument;

import java.util.List;

/**
 * The people who approve a record, decided by app code: {@code "approvers": {"rule": "loans.credit-approvers"}}. A
 * Spring bean, asked once when the step opens. Return emails of active users; at most 200.
 */
public interface WorkflowApprovers {
    /** The name workflow files use. */
    String name();

    List<String> approvers(BaobabDocument record);
}
