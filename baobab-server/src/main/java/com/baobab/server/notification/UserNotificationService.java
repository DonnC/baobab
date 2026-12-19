package com.baobab.server.notification;

import com.baobab.core.document.UserNotification;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import org.springframework.stereotype.Service;

/** In-app inbox items. The in-app channel writes them; their owner marks them read or dismisses them. */
@Service
public class UserNotificationService extends DocumentService<UserNotification> {
    public UserNotificationService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, UserNotification.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
