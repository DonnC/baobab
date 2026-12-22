package com.baobab.server.workflow;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.NotificationBuilder;
import com.baobab.core.notification.Recipient;
import com.baobab.server.notification.Notices;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Sends the workflow's notification events once the transaction commits, to pool keys (role:X, user:x) and people. */
@Component
class WorkflowNotices {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(ZoneId.systemDefault());

    private final Notices notices;
    private final BResourceRegistry registry;

    WorkflowNotices(Notices notices, BResourceRegistry registry) {
        this.notices = notices;
        this.registry = registry;
    }

    /** Sends {@code event} about {@code record} to the given pool keys and emails; nothing when nobody is named. */
    void send(String event, String documentType, BaobabDocument record, Collection<String> keys, Collection<String> emails,
            String state, Map<String, Object> data) {
        List<Recipient> to = new ArrayList<>();
        for (String key : new LinkedHashSet<>(keys)) {
            if (key.startsWith("role:")) to.add(Recipient.role(key.substring(5)));
            else if (key.startsWith("user:")) to.add(Recipient.user(key.substring(5)));
        }
        for (String email : new LinkedHashSet<>(emails)) if (email != null && !email.isBlank() && !"system".equals(email)) to.add(Recipient.user(email));
        if (to.isEmpty()) return;
        NotificationBuilder notice = Baobab.notify(event).document(documentType, record.getName()).to(to)
                .data("record", record.getName()).data("document_type", registry.getRequired(documentType).resourceLabel())
                .data("state", state);
        data.forEach(notice::data);
        notices.send(notice);
    }

    static String dueText(Instant due) {
        return due == null ? "" : " by " + WHEN.format(due);
    }

    static String when(Instant at) {
        return at == null ? "" : WHEN.format(at);
    }
}
