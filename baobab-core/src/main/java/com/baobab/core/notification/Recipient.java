package com.baobab.core.notification;

import com.baobab.core.exception.BaobabNotificationException;

/**
 * Who a notification is for. Built-in kinds: {@code user} (a User's email), {@code role}, {@code email}, {@code phone},
 * {@code field} (a field of the notification's document holding a User, an email or a phone number) and
 * {@code owner} (the document's owner). Apps add kinds with a {@link BaobabRecipientResolver}.
 */
public record Recipient(String kind, String value) {
    public static final String USER = "user";
    public static final String ROLE = "role";
    public static final String EMAIL = "email";
    public static final String PHONE = "phone";
    public static final String FIELD = "field";
    public static final String OWNER = "owner";
    /** Every enabled user of the workspace. Written a page at a time, so it suits workspaces of any size. */
    public static final String EVERYONE = "everyone";

    public Recipient {
        kind = kind == null ? "" : kind.trim().toLowerCase();
        value = value == null ? null : value.trim();
        if (kind.isEmpty()) throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "A recipient needs a kind.");
        if (!OWNER.equals(kind) && !EVERYONE.equals(kind) && (value == null || value.isEmpty()))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "A " + kind + " recipient needs a value.");
    }

    public static Recipient user(String email) { return new Recipient(USER, email); }
    public static Recipient role(String role) { return new Recipient(ROLE, role); }
    public static Recipient email(String address) { return new Recipient(EMAIL, address); }
    public static Recipient phone(String number) { return new Recipient(PHONE, number); }
    public static Recipient field(String fieldname) { return new Recipient(FIELD, fieldname); }
    public static Recipient owner() { return new Recipient(OWNER, null); }
    public static Recipient everyone() { return new Recipient(EVERYONE, null); }

    /** Raw addresses reach people outside the workspace's users. */
    public boolean external() { return EMAIL.equals(kind) || PHONE.equals(kind); }
}
