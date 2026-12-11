package com.baobab.core.notification;

/** A person a notification reaches: a workspace user (by email), or only an address. Any part may be null. */
public record ResolvedRecipient(String user, String email, String phone, String fullName) {
    public static ResolvedRecipient ofEmail(String email) { return new ResolvedRecipient(null, email, null, null); }
    public static ResolvedRecipient ofPhone(String phone) { return new ResolvedRecipient(null, null, phone, null); }

    /** One key per person, so one person reached two ways is notified once per channel. */
    public String key() {
        if (user != null && !user.isBlank()) return "user:" + user.toLowerCase();
        if (email != null && !email.isBlank()) return "email:" + email.toLowerCase();
        return "phone:" + (phone == null ? "" : phone.replaceAll("[\\s-]", ""));
    }
}
