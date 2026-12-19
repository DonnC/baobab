package com.baobab.server.realtime;

import com.baobab.core.realtime.DocumentsChangedEvent;
import com.baobab.core.realtime.RealtimeMessage;
import com.baobab.core.realtime.RealtimePublisher;
import com.baobab.core.utils.BaobabConstants.RealtimeDestinations;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Tells open pages that records of a type changed, after the commit. It names the type and nothing else: each page asks
 * again as its own user. Changes within a second go out as one message, so an import of thousands of records sends few.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DocumentsChangedListener {
    private static final long GATHER_MILLIS = 1000;

    private final RealtimePublisher publisher;
    private final Set<DocumentsChangedEvent> waiting = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService sender = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "baobab-changes");
        thread.setDaemon(true);
        return thread;
    });

    @TransactionalEventListener(fallbackExecution = true)
    public void afterCommit(DocumentsChangedEvent event) {
        if (!sender.isShutdown() && waiting.add(event)) {
            sender.schedule(() -> send(event), GATHER_MILLIS, TimeUnit.MILLISECONDS);
        }
    }

    private void send(DocumentsChangedEvent event) {
        // Before sending: a change that commits from here on gets a message of its own.
        waiting.remove(event);
        try {
            publisher.publishToTenant(event.tenant(), RealtimeDestinations.DOCUMENT_EVENTS, RealtimeMessage.builder()
                    .category(RealtimeDestinations.DOCUMENTS_CHANGED).documentType(event.documentType()).build());
        } catch (RuntimeException failure) {
            // The records are saved. Realtime is a hint; pages still load on their own.
            log.warn("Change message not sent; failureType={}", failure.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void stop() {
        sender.shutdownNow();
    }
}
