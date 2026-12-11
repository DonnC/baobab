package com.baobab.server.notification;

import com.baobab.core.controller.BaobabActions;
import com.baobab.core.document.Notification;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import org.springframework.stereotype.Service;

/**
 * The notification log. Records are written by the notification service only. Sending from REST or Desk needs the
 * {@value #SEND} action; outside addresses and channels other than in-app also need {@value #SEND_EXTERNAL};
 * retrying a failed delivery needs {@value #RETRY}. No role has them until an administrator grants them.
 */
@Service
@BaobabActions({NotificationDocumentService.SEND, NotificationDocumentService.SEND_EXTERNAL, NotificationDocumentService.RETRY})
public class NotificationDocumentService extends DocumentService<Notification> {
    public static final String SEND = "send";
    public static final String SEND_EXTERNAL = "send_external";
    public static final String RETRY = "retry";

    public NotificationDocumentService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, Notification.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
