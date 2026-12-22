package com.baobab.core.workflow;

import com.baobab.core.document.BaobabDocument;

/**
 * Runs before a move and may refuse it, such as "attach the valuation report first": {@code "check": "loans.complete"}.
 * A Spring bean. Throw {@link com.baobab.core.exception.BaobabValidationException} with a message the person can act on.
 */
public interface WorkflowCheck {
    /** The name workflow files use. */
    String name();

    void check(BaobabDocument record, String action);
}
