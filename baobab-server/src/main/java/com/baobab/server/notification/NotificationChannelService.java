package com.baobab.server.notification;

import com.baobab.core.document.NotificationChannel;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.ChannelSettings;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import java.util.Objects;
import java.util.Set;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Notification Channels: checked against the installed channel types, one default per type. */
@Service
public class NotificationChannelService extends DocumentService<NotificationChannel> {
    private final NotificationChannels channels;
    private final BaobabSecrets secretBox;
    private final BaobabJsonUtils json;

    public NotificationChannelService(BaobabDB db, BResourceRegistry registry, @Lazy NotificationChannels channels,
                                      BaobabSecrets secretBox, BaobabJsonUtils json) {
        super(db, registry, NotificationChannel.class);
        this.channels = channels;
        this.secretBox = secretBox;
        this.json = json;
    }

    @Override
    protected void validate(NotificationChannel channel) {
        channel.setChannelName(trimmed(channel.getChannelName()));
        channel.setChannelType(trimmed(NotificationChannels.normalize(channel.getChannelType())));
        channel.setProvider(trimmed(channel.getProvider()));
        if (channel.getChannelName() == null) throw new BaobabValidationException("Name is required.");
        if (channel.getChannelType() == null) throw new BaobabValidationException("Type is required.");
        if (NotificationChannels.SYSTEM.equals(channel.getChannelType()))
            throw new BaobabValidationException("In-app notifications need no channel.");
        if (!channels.types().contains(channel.getChannelType()))
            throw new BaobabValidationException("Type must be one of: "
                    + String.join(", ", channels.types().stream().filter(type -> !NotificationChannels.SYSTEM.equals(type)).toList()) + ".");
        channels.require(channel.getChannelType(), channel.getProvider());
        String settings = trimmed(channel.getSettings());
        if (settings != null) {
            try {
                if (!(json.read(settings, Object.class) instanceof Map<?, ?>)) throw new IllegalArgumentException();
            } catch (RuntimeException invalid) {
                throw new BaobabValidationException("Settings must be a JSON object, such as {\"host\": \"smtp.example.org\"}.");
            }
        }
        channel.setSettings(settings);
        requireSecretForNewDestination(channel);
        if (channel.getEnabled() == null) channel.setEnabled(true);
        if (channel.getIsDefault() == null) channel.setIsDefault(false);
    }

    /** Settings that say where a channel sends; changing any of them would send its stored secret somewhere new. */
    static final Set<String> DESTINATION = Set.of("host", "port", "url", "endpoint", "base_url", "api_url", "server", "security");

    /** A stored password or key goes only where it was entered for: a new destination needs it entered again. */
    private void requireSecretForNewDestination(NotificationChannel channel) {
        if (channel.getName() == null) return;
        var stored = getDocument(BaobabConstants.Resources.NOTIFICATION_CHANNEL, channel.getName()).orElse(null);
        if (stored == null || stored.getSecret() == null || stored.getSecret().isBlank()) return;
        if (!Objects.equals(stored.getSecret(), channel.getSecret())) return;
        Map<String, Object> before = BaobabJsonUtils.toMap(stored.getSettings()), after = BaobabJsonUtils.toMap(channel.getSettings());
        for (String key : DESTINATION) {
            if (!Objects.equals(String.valueOf(before.get(key)), String.valueOf(after.get(key))))
                throw new BaobabValidationException("Enter the password or key again when you change where this channel sends ("
                        + key + "), so a stored secret never goes to a new server.");
        }
    }

    @Override
    protected void afterSave(NotificationChannel channel) {
        if (!Boolean.TRUE.equals(channel.getIsDefault())) return;
        for (NotificationChannel other : BaobabPages.all((filters, order, size) -> getList(BaobabConstants.Resources.NOTIFICATION_CHANNEL, filters, order, size, 0), List.of(
                new FilterCriterion("channel_type", SqlFilterOperator.EQ, channel.getChannelType()),
                new FilterCriterion("is_default", SqlFilterOperator.EQ, true)))) {
            if (!other.getName().equals(channel.getName())) {
                other.setIsDefault(false);
                save(other);
            }
        }
    }

    /** The channel to use for {@code type}: the enabled default, or the only enabled one. */
    public Optional<NotificationChannel> forType(String type) {
        List<NotificationChannel> enabled = BaobabPages.all((filters, order, size) -> getList(BaobabConstants.Resources.NOTIFICATION_CHANNEL, filters, order, size, 0), List.of(
                new FilterCriterion("channel_type", SqlFilterOperator.EQ, type),
                new FilterCriterion("enabled", SqlFilterOperator.EQ, true)));
        return enabled.stream().filter(channel -> Boolean.TRUE.equals(channel.getIsDefault())).findFirst()
                .or(() -> enabled.size() == 1 ? Optional.of(enabled.get(0)) : Optional.empty());
    }

    /** Settings with the secret decrypted, for sending. */
    public ChannelSettings settings(NotificationChannel channel) {
        String secret = channel.getSecret() == null || channel.getSecret().isBlank() ? null : secretBox.reveal(channel, "secret");
        return new ChannelSettings(channel.getName(), BaobabJsonUtils.toMap(channel.getSettings()), secret);
    }

    private static String trimmed(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
