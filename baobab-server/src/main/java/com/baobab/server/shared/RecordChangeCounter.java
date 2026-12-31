package com.baobab.server.shared;

import com.baobab.core.counter.BaobabCounters;
import com.baobab.core.realtime.DocumentsChangedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Moves {@link BaobabCounters#recordChanges} on after each committed save or delete, so caches keyed by it (home
 * numbers, app caches) are fresh on every server at once.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RecordChangeCounter {
    private final BaobabCounters counters;

    @TransactionalEventListener(fallbackExecution = true)
    public void afterCommit(DocumentsChangedEvent event) {
        if (event.tenant() == null || event.documentType() == null) return;
        try {
            counters.named(BaobabCounters.RECORD_CHANGES).inWorkspace(event.tenant()).add(event.documentType());
        } catch (RuntimeException failure) {
            // The records are saved. Caches keyed by the count still expire on their own.
            log.warn("Change count not moved on; failureType={}", failure.getClass().getSimpleName());
        }
    }
}
