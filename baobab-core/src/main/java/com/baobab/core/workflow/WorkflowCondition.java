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

    boolean test(BaobabDocument record);
}
