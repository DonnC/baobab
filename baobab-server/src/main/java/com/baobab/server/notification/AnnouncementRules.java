package com.baobab.server.notification;

import com.baobab.core.document.Announcement;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.notification.Recipient;
import com.baobab.core.utils.BaobabConstants;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * A sent announcement is a record of what people were told: only Send and Withdraw change it. A new one always
 * starts as a draft, whatever the request says.
 */
@Component
public class AnnouncementRules {

    /** The same defaults as the form, for announcements made through the API: everyone, for a week. */
    @BaobabHook(resource = BaobabConstants.Resources.ANNOUNCEMENT, event = HookEvent.BEFORE_VALIDATE)
    public void defaults(HookContext context) {
        if (!(context.document() instanceof Announcement announcement) || context.oldDocument() != null) return;
        if (announcement.getRecipients().isEmpty()) announcement.setRecipients(List.of(Recipient.EVERYONE));
        if (announcement.getShowUntil() == null) announcement.setShowUntil(Instant.now().plus(Duration.ofDays(7)));
    }

    @BaobabHook(resource = BaobabConstants.Resources.ANNOUNCEMENT, event = HookEvent.BEFORE_SAVE)
    public void check(HookContext context) {
        if (context.document() == null || context.systemMode()) return;
        Object stored = context.oldDocument() == null ? null : context.oldDocument().fieldValue("status");
        if (stored != null && !Announcement.DRAFT.equals(String.valueOf(stored)) && !String.valueOf(stored).isBlank())
            throw new BaobabValidationException("A sent announcement cannot be changed. Withdraw it, or duplicate it to send a changed one.");
        var data = context.document().getData();
        data.put("status", Announcement.DRAFT);
        data.put("sent_at", null);
        data.put("notification", null);
        data.put("reached", null);
        data.put("acknowledged", null);
    }
}
