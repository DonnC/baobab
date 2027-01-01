package com.baobab.core.workflow;

import com.baobab.core.document.BaobabDocument;

/**
 * A route condition written in Java, for what field conditions cannot say. A Spring bean; a workflow names it in a
 * move's {@code when}: {@code "when": "loans.big-ticket"}. It must be quick, read only, and give the same answer for the
 * same record. When it throws, the request is held rather than routed.
 */
public interface WorkflowCondition {
    /** The name workflow files use, such as {@code loans.big-ticket}. */
    String name();

    /** What administrators see in the guided editor's lists; the name when not given. */
    default String label() {
        return name();
    }

    /** One plain sentence on when it is true, such as "The loan is above the branch's limit", shown under the choice so nobody needs to read Java to pick it. */
    default String description() {
        return "";
    }

    boolean test(BaobabDocument record);
}
