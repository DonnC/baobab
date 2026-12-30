package com.baobab.core.notification;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotificationException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects a notification, then {@link #send()} or {@link #sendNow()}:
 *
 * <pre>{@code
 * Baobab.notify("task.assigned").document(task).to(Recipient.user(task.getAssignedTo()))
 *       .subject("{{ doc.subject }} is yours").send();
 * }</pre>
 */
public final class NotificationBuilder {
    private final BaobabNotifications sender;
    private final String event;
    private final List<String> channels = new ArrayList<>();
    private final List<Recipient> recipients = new ArrayList<>();
    private final Map<String, Object> data = new LinkedHashMap<>();
    private String via;
    private String subject;
    private String body;
    private String text;
    private String actionUrl;
    private String referenceType;
    private String referenceName;
    private NotificationPriority priority = NotificationPriority.NORMAL;
    private String dedupeKey;
    private Duration dedupeWindow;
    private String source;
    private java.time.Instant sendAt;
    private String template;
    private boolean mandatory;
    private boolean printoutAsWorkspace;

    NotificationBuilder(BaobabNotifications sender, String event) {
        this.sender = sender;
        this.event = event == null || event.isBlank() ? null : event.trim();
    }

    /** Channel types, such as {@code system} (Desk), {@code email}, {@code phone}. Without any, in-app only. */
    public NotificationBuilder channels(String... types) { channels.addAll(Arrays.asList(types)); return this; }

    /** One Notification Channel by name; its type is used. */
    public NotificationBuilder via(String channel) { this.via = channel; return this; }

    public NotificationBuilder to(Recipient... people) { recipients.addAll(Arrays.asList(people)); return this; }

    public NotificationBuilder to(List<Recipient> people) { recipients.addAll(people); return this; }

    public NotificationBuilder subject(String value) { this.subject = value; return this; }

    /** HTML body. Values placed with {@code {{ }}} are HTML-escaped. */
    public NotificationBuilder body(String value) { this.body = value; return this; }

    /** Plain-text body for SMS and other text channels; derived from the body when not given. */
    public NotificationBuilder text(String value) { this.text = value; return this; }

    /** Where the notification leads: a Desk path (see {@link DeskLinks}) or an http(s) address. Defaults to the document's form. */
    public NotificationBuilder link(String url) { this.actionUrl = url; return this; }

    /** The document it is about: its fields are {@code {{ doc.* }}}, and in-app items link to it. */
    public NotificationBuilder document(BaobabDocument document) {
        if (document != null) {
            this.referenceType = document.getResourceType() != null ? document.getResourceType() : document.getClass().getSimpleName();
            this.referenceName = document.getName();
        }
        return this;
    }

    public NotificationBuilder document(String documentType, String name) {
        this.referenceType = documentType;
        this.referenceName = name;
        return this;
    }

    /** Shown as a banner across the top of Desk, besides the bell, until it is closed or this time passes. */
    public static final String BANNER = "banner";
    /** Where {@link #banner} keeps its display and end time in the notification's values. */
    public static final String DISPLAY = "display";
    public static final String SHOW_UNTIL = "show_until";

    /**
     * Also shows the notice as a banner at the top of each recipient's Desk until they close it or {@code until}
     * passes; it stays in their bell like any notice. Banners need the {@code system} channel, which is the default.
     *
     * <pre>{@code
     * Baobab.notify("stock.low").to(Recipient.role("Store Keeper"))
     *     .subject("Stock below minimum").banner(Duration.ofDays(2)).send();
     * }</pre>
     */
    public NotificationBuilder banner(java.time.Instant until) {
        if (until == null) throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "A banner needs a time to stop showing.");
        data.put(DISPLAY, BANNER);
        data.put(SHOW_UNTIL, until.toString());
        return this;
    }

    /** {@link #banner(java.time.Instant)} for this long from now. */
    public NotificationBuilder banner(Duration showFor) {
        return banner(java.time.Instant.now().plus(showFor == null ? Duration.ofDays(1) : showFor));
    }

    /** Shown as a pop-up over Desk when the person next opens it, besides the bell. */
    public static final String DIALOG = "dialog";
    /** Where {@link #acknowledge()} and {@link #action} keep their choice in the notification's values. */
    public static final String NEEDS_ACKNOWLEDGEMENT = "needs_acknowledgement";
    public static final String ACTION_LABEL = "action_label";

    /**
     * Also shows the notice as a pop-up when each recipient next opens Desk (after signing in, or on their next page
     * load), until {@code until} passes. They can close it, which marks it read, or choose Remind me later (until
     * their next sign-in, or a few hours). Add
     * {@link #acknowledge()} when they must confirm they read it, and {@link #action} for one button. Pop-ups need the
     * {@code system} channel, which is the default.
     *
     * <pre>{@code
     * Baobab.notify("policy.changed").to(Recipient.everyone())
     *     .subject("New leave policy").text("Please read the new leave policy before booking leave.")
     *     .dialog(Duration.ofDays(14)).acknowledge()
     *     .action("Read the policy", "/desk/documents/Policy/LEAVE-2027")
     *     .send();
     * }</pre>
     */
    public NotificationBuilder dialog(java.time.Instant until) {
        if (until == null) throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "A pop-up needs a time to stop showing.");
        data.put(DISPLAY, DIALOG);
        data.put(SHOW_UNTIL, until.toString());
        return this;
    }

    /** {@link #dialog(java.time.Instant)} for this long from now. */
    public NotificationBuilder dialog(Duration showFor) {
        return dialog(java.time.Instant.now().plus(showFor == null ? Duration.ofDays(1) : showFor));
    }

    /**
     * The pop-up must be confirmed with "I've read this": it has no Close, and it keeps showing until confirmed or
     * its time passes. Who confirmed and when is kept on each person's copy. Only for {@link #dialog} notices.
     */
    public NotificationBuilder acknowledge() {
        data.put(NEEDS_ACKNOWLEDGEMENT, true);
        return this;
    }

    /**
     * One button on the pop-up or notice, opening a page inside Desk such as a record. The link must start with
     * {@code /}; addresses outside Baobab are refused.
     */
    public NotificationBuilder action(String label, String link) {
        if (label == null || label.isBlank() || link == null || !link.startsWith("/") || link.startsWith("//"))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "A button needs a label and a link inside Baobab that starts with /.");
        data.put(ACTION_LABEL, label.strip());
        this.actionUrl = link;
        return this;
    }

    /** Values for {@code {{ data.* }}}, also passed to webhooks and app channels. */
    public NotificationBuilder data(Map<String, ?> values) { data.putAll(values); return this; }

    public NotificationBuilder data(String key, Object value) { data.put(key, value); return this; }

    /**
     * Attaches the record's PDF printout, with its default layout, on channels that carry files. Each person gets it
     * as they may see the record; someone who may not read it gets the message without it.
     */
    public NotificationBuilder attachPrintout() { return attachPrintout(""); }

    /** Attaches the record's printout with the Print Layout titled {@code layout}. */
    public NotificationBuilder attachPrintout(String layout) {
        data.put(ChannelAttachment.PRINTOUT, layout == null ? "" : layout);
        return this;
    }

    /**
     * Prints the attached printout once, of the whole record as its layout shows it, for every recipient, outside
     * addresses included: for invoices, statements and letters meant to go out complete. Passwords and secrets still
     * never print. Only server code can ask for this; REST never can.
     */
    public NotificationBuilder printoutAsWorkspace() {
        if (!data.containsKey(ChannelAttachment.PRINTOUT)) data.put(ChannelAttachment.PRINTOUT, "");
        printoutAsWorkspace = true;
        return this;
    }

    public NotificationBuilder priority(NotificationPriority value) { this.priority = value; return this; }

    /** A repeat with the same key within an hour is recorded as suppressed and not sent. */
    public NotificationBuilder key(String value) { this.dedupeKey = value; return this; }

    public NotificationBuilder key(String value, Duration window) { this.dedupeKey = value; this.dedupeWindow = window; return this; }

    /** Where the notification came from, shown in the log; {@code code} by default. */
    public NotificationBuilder source(String value) { this.source = value; return this; }

    /** Sends at this time instead of right after commit. */
    public NotificationBuilder at(java.time.Instant time) { this.sendAt = time; return this; }

    /** Sends this long after the call instead of right after commit. */
    public NotificationBuilder after(Duration delay) { this.sendAt = delay == null ? null : java.time.Instant.now().plus(delay); return this; }

    /** Uses this Notification Template's wording, instead of the event's template or defaults. */
    public NotificationBuilder template(String name) { this.template = name; return this; }

    /** Sends even to people who muted this event or channel. Keep it for messages they must not miss. */
    public NotificationBuilder mandatory() { this.mandatory = true; return this; }

    public NotificationRequest request() {
        return new NotificationRequest(event, channels, via, recipients, subject, body, text, actionUrl,
                referenceType, referenceName, data, priority, dedupeKey, dedupeWindow, source, sendAt, template, mandatory,
                printoutAsWorkspace);
    }

    /**
     * Records it with the caller's transaction and sends in the background after commit, or at the time given with
     * {@link #at} or {@link #after}. Returns the Notification's name.
     */
    public String send() { return sender.send(request()); }

    /** Records it and sends before returning, reporting each delivery. For jobs and scripts that need the result. */
    public NotificationOutcome sendNow() { return sender.sendNow(request()); }
}
