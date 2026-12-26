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

    /** What administrators see in the guided editor's lists; the name when not given. */
    default String label() {
        return name();
    }

    /** One plain sentence on who approves, such as "The credit officers for the loan's amount", shown under the choice so nobody needs to read Java to pick it. */
    default String description() {
        return "";
    }

    List<String> approvers(BaobabDocument record);

    /**
     * One choice a rule offers, such as one per responsibility. A workflow names it as {@code "rule:value"}, for example
     * {@code "organization.unit-holders:Credit Committee"}.
     */
    record Variant(String value, String label, String description) {}

    /**
     * The choices this rule offers for a document type (null when none is chosen yet), listed in the guided editor as
     * their own approvers. None by default; at most 200 are listed. A workflow file may also name a value not listed.
     */
    default List<Variant> variants(String documentType) {
        return List.of();
    }

    /** The approvers for one variant; rules that offer variants override this. Others ignore the value. */
    default List<String> approvers(BaobabDocument record, String variant) {
        return approvers(record);
    }
}
