package com.baobab.server.audit;

import com.baobab.core.audit.*;
import com.baobab.core.realtime.*;
import com.baobab.core.utils.BaobabConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class VersionRealtimeListener {
    private final RealtimePublisher publisher;

    @TransactionalEventListener
    public void afterCommit(VersionRecordedEvent event) {
        try {
            publisher.publishToTenant(event.tenant(),BaobabConstants.RealtimeDestinations.DOCUMENT_EVENTS,
                    RealtimeMessage.builder().category(AuditFields.VERSION_RECORDED).documentType(event.documentType())
                            .payload(Map.of(BaobabConstants.FIELD_ID,event.documentId(),AuditFields.VERSION_ID,event.versionName())).build());
        } catch (RuntimeException failure) {
            // The record is committed. Realtime is a hint; manual refresh remains available.
            log.warn("Version notification unavailable; failureType={}",failure.getClass().getSimpleName());
        }
    }
}
