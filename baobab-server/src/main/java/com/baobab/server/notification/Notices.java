package com.baobab.server.notification;

import com.baobab.core.notification.NotificationBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Notices the framework sends about something a person did, which must stand even if telling others fails. */
@Component
public class Notices {
    private static final Logger log = LoggerFactory.getLogger(Notices.class);

    private final NotificationChannelService channels;
    private final TransactionTemplate savepoint;

    public Notices(NotificationChannelService channels, PlatformTransactionManager transactions) {
        this.channels = channels;
        this.savepoint = new TransactionTemplate(transactions);
        this.savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    /** Sends once the caller's transaction commits. A failure is logged and undoes only the notice. */
    public void send(NotificationBuilder notice) {
        try {
            savepoint.executeWithoutResult(status -> {
                // Without an email channel the inbox is enough; a failed email for every notice would only be noise.
                if (channels.forType("email").isEmpty()) notice.channels("system");
                notice.send();
            });
        } catch (RuntimeException failure) {
            log.warn("Notice {} not recorded: {}", notice.request().event(), failure.getMessage());
        }
    }
}
