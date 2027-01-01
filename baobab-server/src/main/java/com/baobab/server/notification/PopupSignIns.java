package com.baobab.server.notification;

import com.baobab.core.notification.NotificationBuilder;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSignInEvent;
import com.baobab.core.utils.BaobabConstants;
import java.util.Locale;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Remind me later lasts until the person next signs in, or a few hours, whichever comes first: a successful sign-in
 * brings their put-off pop-ups back. It listens to {@link BaobabSignInEvent} like any app can, off the sign-in request.
 */
@Component
class PopupSignIns {
    private final JdbcTemplate jdbc;
    private final BaobabDB db;

    PopupSignIns(JdbcTemplate jdbc, BaobabDB db) {
        this.jdbc = jdbc;
        this.db = db;
    }

    @EventListener
    void signedIn(BaobabSignInEvent event) {
        if (event.outcome() != BaobabSignInEvent.Outcome.SUCCEEDED || event.username().isBlank()) return;
        // Only this person's pop-ups still waiting (idx_inbox_dialog), so the update stays small however big the inbox.
        jdbc.update("UPDATE " + db.table(BaobabConstants.Resources.USER_NOTIFICATION) + " SET remind_at = NULL"
                        + " WHERE tenant_id = ? AND owner = ? AND display = ? AND acknowledged_at IS NULL AND dismissed = false"
                        + " AND remind_at IS NOT NULL",
                event.tenantId(), event.username().toLowerCase(Locale.ROOT), NotificationBuilder.DIALOG);
    }
}
