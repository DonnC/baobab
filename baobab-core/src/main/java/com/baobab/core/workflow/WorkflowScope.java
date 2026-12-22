package com.baobab.core.workflow;

import com.baobab.core.document.BaobabDocument;

/**
 * Narrows a pool to the people responsible for this record, such as managers of the record's own branch:
 * {@code {"role": "Branch Manager", "scope": "same-branch"}}. A Spring bean, asked whenever someone may act and for
 * each row of My approvals, so keep it to a lookup the app caches.
 */
public interface WorkflowScope {
    /** The name workflow files use. */
    String name();

    /** Whether {@code user} (an email) is responsible for {@code record}. */
    boolean covers(String user, BaobabDocument record);
}
