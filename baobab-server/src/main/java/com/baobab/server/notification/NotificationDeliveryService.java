package com.baobab.server.notification;

import com.baobab.core.document.NotificationDelivery;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import org.springframework.stereotype.Service;

/** Deliveries change on every attempt and are claimed with conditional updates, so they are never cached. */
@Service
public class NotificationDeliveryService extends DocumentService<NotificationDelivery> {
    public NotificationDeliveryService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, NotificationDelivery.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
