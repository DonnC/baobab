package com.baobab.core.notification;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** What a channel reports after a send: the provider's id for the message, when it gives one. */
@NullMarked
public record DeliveryResult(@Nullable String providerMessageId) {
    public static DeliveryResult sent() { return new DeliveryResult(null); }
    public static DeliveryResult sent(@Nullable String providerMessageId) { return new DeliveryResult(providerMessageId); }
}
