package com.baobab.core.notification;

/** What a channel reports after a send: the provider's id for the message, when it gives one. */
public record DeliveryResult(String providerMessageId) {
    public static DeliveryResult sent() { return new DeliveryResult(null); }
    public static DeliveryResult sent(String providerMessageId) { return new DeliveryResult(providerMessageId); }
}
