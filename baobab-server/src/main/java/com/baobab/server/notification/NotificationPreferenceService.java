package com.baobab.server.notification;

import com.baobab.core.document.NotificationPreference;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What each person has muted: an event on a channel type, an event everywhere, or a channel type for everything. A blank
 * event or channel type means all. Mandatory notifications ignore it. People change only their own, through
 * {@code /api/notifications/preferences}.
 */
@Service
public class NotificationPreferenceService extends DocumentService<NotificationPreference> {
    /** One muted pair; blank means all. */
    public record Muted(String event, String channelType) {
        public Muted {
            event = event == null ? "" : event.trim();
            channelType = NotificationChannels.normalize(channelType);
        }

        boolean covers(String otherEvent, String otherChannel) {
            return (event.isEmpty() || event.equals(otherEvent == null ? "" : otherEvent))
                    && (channelType.isEmpty() || channelType.equals(otherChannel));
        }
    }

    public NotificationPreferenceService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, NotificationPreference.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }

    public List<NotificationPreference> records(String user) {
        return getList(BaobabConstants.Resources.NOTIFICATION_PREFERENCE,
                List.of(new FilterCriterion("owner", SqlFilterOperator.EQ, user)), 500, 0);
    }

    public Set<Muted> muted(String user) {
        if (user == null || user.isBlank()) return Set.of();
        Set<Muted> muted = new LinkedHashSet<>();
        for (NotificationPreference record : records(user)) {
            if (!Boolean.FALSE.equals(record.getMuted())) muted.add(new Muted(record.getEvent(), record.getChannelType()));
        }
        return muted;
    }

    /** Replaces the person's muted list. */
    public Set<Muted> replace(String user, Set<Muted> wanted) {
        List<Muted> missing = new ArrayList<>(wanted);
        for (NotificationPreference record : records(user)) {
            Muted existing = new Muted(record.getEvent(), record.getChannelType());
            if (missing.remove(existing) && !Boolean.FALSE.equals(record.getMuted())) continue;
            delete(record);
        }
        for (Muted pair : missing) {
            NotificationPreference record = new NotificationPreference();
            record.setResourceType(BaobabConstants.Resources.NOTIFICATION_PREFERENCE);
            record.setOwner(user);
            record.setEvent(pair.event().isEmpty() ? null : pair.event());
            record.setChannelType(pair.channelType().isEmpty() ? null : pair.channelType());
            record.setMuted(true);
            insert(BaobabConstants.Resources.NOTIFICATION_PREFERENCE, record);
        }
        return muted(user);
    }

    static boolean mutes(Set<Muted> muted, String event, String channelType) {
        return muted.stream().anyMatch(pair -> pair.covers(event, channelType));
    }
}
