package com.baobab.core.workflow;

import com.baobab.core.document.BaobabDocument;

/**
 * Runs before a move and may refuse it, such as "attach the valuation report first": {@code "check": "loans.complete"}.
 * A Spring bean. Throw {@link com.baobab.core.exception.BaobabValidationException} with a message the person can act on.
 */
public interface WorkflowCheck {
    /** The name workflow files use. */
    String name();

    /** What administrators see in the guided editor's lists; the name when not given. */
    default String label() {
        return name();
    }

    /** One plain sentence on what it checks, such as "The valuation report is attached", shown under the choice so nobody needs to read Java to pick it. */
    default String description() {
        return "";
    }

    void check(BaobabDocument record, String action);
}
