package com.baobab.server.workflow;

import com.baobab.core.counter.BaobabCounter;
import com.baobab.core.counter.BaobabCounters;
import com.baobab.core.utils.CommittedEffects;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * A workspace's count of committed workflow changes (steps, approver lists, delegations), shared by every server.
 * Caches of who may decide what, such as the My approvals badge, put it in their keys to stay fresh everywhere.
 */
@Component
@Slf4j
class WorkflowChanges {
    static final String REQUESTS = "requests";
    static final String DELEGATIONS = "delegations";
    private final BaobabCounter counter;

    WorkflowChanges(BaobabCounters counters) {
        this.counter = counters.named("baobab.workflow-changes");
    }

    /** Counts a change to steps or approver lists once the transaction commits. */
    void touched() {
        touched(REQUESTS);
    }

    /** Counts a change of {@code what} ({@link #REQUESTS} or {@link #DELEGATIONS}) once the transaction commits. */
    void touched(String what) {
        CommittedEffects.run(() -> {
            try {
                counter.add(what);
            } catch (RuntimeException failure) {
                log.warn("Workflow change not counted; failureType={}", failure.getClass().getSimpleName());
            }
        });
    }

    /** The current count of {@code what}, or -1 when it cannot be read (callers then rely on their expiry). */
    long generation(String what) {
        try {
            return counter.get(what);
        } catch (RuntimeException unavailable) {
            return -1;
        }
    }

    /** Both counts in one call, as "requests:delegations", or null when they cannot be read. */
    String both() {
        try {
            var counts = counter.getAll(List.of(REQUESTS, DELEGATIONS));
            return counts.get(REQUESTS) + ":" + counts.get(DELEGATIONS);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }
}
