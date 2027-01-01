package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.BaobabNotificationChannel;
import com.baobab.core.notification.NotificationAddress;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;

/** The channel implementations on this server, built in and from apps. */
@Component
public class NotificationChannels {
    /** Desk's own notifications: the bell and the inbox. */
    public static final String SYSTEM = "system";

    /** Messages to a phone number; the provider decides whether they go as SMS, WhatsApp or otherwise. */
    public static final String PHONE = "phone";
    /** Types that were separate before Phone covered them; still accepted from app code and old settings. */
    private static final Set<String> FORMER_PHONE_TYPES = Set.of("sms", "whatsapp");

    /** A channel type trimmed; null becomes blank, and the former {@code sms} and {@code whatsapp} become {@code phone}. */
    public static String normalize(String type) {
        String trimmed = type == null ? "" : type.trim();
        return FORMER_PHONE_TYPES.contains(trimmed.toLowerCase(Locale.ROOT)) ? PHONE : trimmed;
    }

    /** The former type names, for the one-time move of stored settings. */
    static Set<String> formerPhoneTypes() {
        return FORMER_PHONE_TYPES;
    }

    private final List<BaobabNotificationChannel> channels;

    public NotificationChannels(List<BaobabNotificationChannel> channels) {
        this.channels = List.copyOf(channels);
    }

    public SortedSet<String> types() {
        SortedSet<String> types = new TreeSet<>();
        channels.forEach(channel -> types.add(channel.type()));
        return types;
    }

    /** Installed types that reach people, which people can mute; a webhook reaches a system. */
    public SortedSet<String> personalTypes() {
        SortedSet<String> types = new TreeSet<>();
        channels.stream().filter(channel -> channel.address() != NotificationAddress.NONE)
                .forEach(channel -> types.add(channel.type()));
        return types;
    }

    /** The type's name in Desk, from its first implementation; the type itself when none is installed. */
    public String typeLabel(String type) {
        return channels.stream().filter(channel -> channel.type().equals(type)).map(BaobabNotificationChannel::typeLabel)
                .findFirst().orElse(type);
    }

    /** Every installed type's name in Desk, by type. */
    public SortedMap<String, String> typeLabels() {
        SortedMap<String, String> labels = new TreeMap<>();
        types().forEach(type -> labels.put(type, typeLabel(type)));
        return labels;
    }

    /** The implementations of {@code type}, in bean order: the framework's own provider first, then apps' by {@code @Order}. */
    public List<BaobabNotificationChannel> ofType(String type) {
        return channels.stream().filter(channel -> channel.type().equals(type)).toList();
    }

    /** Each installed type with its providers, in the same order as {@link #ofType}. */
    public SortedMap<String, List<String>> providers() {
        SortedMap<String, List<String>> providers = new TreeMap<>();
        for (BaobabNotificationChannel channel : channels)
            providers.computeIfAbsent(channel.type(), ignored -> new ArrayList<>()).add(channel.provider());
        return providers;
    }

    /** The implementation for {@code type} and {@code provider}; an empty provider means the type's only one. */
    public BaobabNotificationChannel require(String rawType, String provider) {
        String type = normalize(rawType);
        List<BaobabNotificationChannel> ofType = channels.stream().filter(channel -> channel.type().equals(type)).toList();
        if (ofType.isEmpty())
            throw new BaobabNotificationException(BaobabNotificationException.Reason.NO_CHANNEL,
                    "No channel type \"" + type + "\" is installed. Installed: " + String.join(", ", types()) + ".");
        if (provider == null || provider.isBlank()) {
            if (ofType.size() == 1) return ofType.get(0);
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS,
                    "Channel type \"" + type + "\" has several providers; choose one of: "
                            + String.join(", ", ofType.stream().map(BaobabNotificationChannel::provider).sorted().toList()) + ".");
        }
        return ofType.stream().filter(channel -> channel.provider().equals(provider.trim())).findFirst()
                .orElseThrow(() -> new BaobabNotificationException(BaobabNotificationException.Reason.NO_CHANNEL,
                        "Channel type \"" + type + "\" has no provider \"" + provider + "\"."));
    }

    public Optional<BaobabNotificationChannel> find(String type, String provider) {
        try {
            return Optional.of(require(type, provider));
        } catch (BaobabNotificationException missing) {
            return Optional.empty();
        }
    }
}
