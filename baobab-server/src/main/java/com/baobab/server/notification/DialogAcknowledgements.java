package com.baobab.server.notification;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * When someone confirms a pop-up that needs acknowledgement: the confirmation goes into the audit trail, which keeps
 * it after the notice itself is purged, and the announcement it came from counts it. Apps can listen the same way,
 * with an after-save hook on {@code UserNotification} that checks {@code acknowledged_at}.
 */
@Component
class DialogAcknowledgements {
    static final String ACTION = "notification.acknowledged";

    private final AuditRecorder audit;
    private final JdbcTemplate jdbc;
    private final BaobabDB db;
    private final AnnouncementService announcements;

    DialogAcknowledgements(AuditRecorder audit, JdbcTemplate jdbc, BaobabDB db, AnnouncementService announcements) {
        this.audit = audit;
        this.jdbc = jdbc;
        this.db = db;
        this.announcements = announcements;
    }

    @BaobabHook(resource = BaobabConstants.Resources.USER_NOTIFICATION, event = HookEvent.AFTER_SAVE)
    public void acknowledged(HookContext context) {
        if (context.document() == null || context.document().fieldValue("acknowledged_at") == null) return;
        if (context.oldDocument() != null && context.oldDocument().fieldValue("acknowledged_at") != null) return;
        Object notification = context.document().fieldValue("notification");
        audit.record(AuditEventRequest.builder().action(ACTION).category(AuditCategory.APPLICATION).outcome(AuditOutcome.COMPLETED)
                .referenceType(BaobabConstants.Resources.NOTIFICATION).referenceName(notification == null ? null : notification.toString())
                .label(String.valueOf(context.document().fieldValue("title")))
                .source("notifications").details(Map.of("person", String.valueOf(context.document().getOwner()))).build());
        if (notification == null) return;
        String table = db.table(BaobabConstants.Resources.ANNOUNCEMENT), tenant = TenantContext.requireTenantId();
        // One counter update, not a record save: many people confirming at once do not queue behind each other's versions.
        for (String name : jdbc.queryForList("SELECT name FROM " + table + " WHERE tenant_id = ? AND notification = ?",
                String.class, tenant, notification.toString())) {
            jdbc.update("UPDATE " + table + " SET acknowledged = COALESCE(acknowledged, 0) + 1 WHERE tenant_id = ? AND name = ?", tenant, name);
            announcements.forgetCached(BaobabConstants.Resources.ANNOUNCEMENT, name);
        }
    }
}
