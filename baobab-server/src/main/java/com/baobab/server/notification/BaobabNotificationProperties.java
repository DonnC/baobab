package com.baobab.server.notification;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Site settings for notifications ({@code baobab.notifications.*}). Channels themselves are Notification Channel
 * records in each workspace.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "baobab.notifications")
public class BaobabNotificationProperties {
    /** Threads that send; sends never run on a request thread. */
    private int workers = 2;
    /** Deliveries waiting for a worker; when full, the sweeper picks the rest up. */
    private int queueCapacity = 1000;
    /** Attempts before a delivery is marked Failed. */
    private int maxAttempts = 5;
    /** Notifications one user may send through the REST API per minute. */
    private int rateLimitPerMinute = 30;
    /** How often due and interrupted deliveries are picked up, in milliseconds. */
    private long sweepIntervalMs = 15_000;
    /** Most people one notification may reach; a larger audience is refused with the number. */
    private int maxRecipients = 20_000;
    /**
     * People reached in the change that sends the notification; a larger audience is written by a background batch,
     * a page at a time, after the change commits.
     */
    private int inlineRecipients = 100;
    /** People read and written per page when a large audience is written in the background (1 to 1000). */
    private int audiencePageSize = 200;
    /**
     * The address people open Desk at, such as {@code https://ops.example.org}. Emails need it for their "Open"
     * button and the logo; without it they are sent without both.
     */
    private String siteUrl = "";
    /** Webhooks and HTTP gateways. */
    private Http http = new Http();

    @Getter
    @Setter
    public static class Http {
        /** Allow webhooks and gateways to reach private, loopback and link-local addresses. Off: those are refused. */
        private boolean allowPrivateAddresses = false;
        private int timeoutSeconds = 10;
    }
}
