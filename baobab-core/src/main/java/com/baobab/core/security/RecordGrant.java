package com.baobab.core.security;

import com.baobab.core.document.RecordShare;

import java.time.Instant;

/**
 * Who gets a record and what they may do with it: {@code RecordGrant.user("ana@example.org").edit().until(friday)}.
 *
 * @param recipient a user's email or id, or a role's name or id
 * @param access    Read (also when null) or Edit
 * @param expiresAt when it ends, or null for no end
 */
public record RecordGrant(String recipientType, String recipient, String access, Instant expiresAt, String reason) {

    /** Lets one user open the record. */
    public static RecordGrant user(String emailOrId) {
        return new RecordGrant(RecordShare.USER, emailOrId, RecordShare.READ, null, null);
    }

    /** Lets everyone who holds the role open the record. */
    public static RecordGrant role(String nameOrId) {
        return new RecordGrant(RecordShare.ROLE, nameOrId, RecordShare.READ, null, null);
    }

    /** Lets them change it too. */
    public RecordGrant edit() {
        return new RecordGrant(recipientType, recipient, RecordShare.EDIT, expiresAt, reason);
    }

    public RecordGrant until(Instant end) {
        return new RecordGrant(recipientType, recipient, access, end, reason);
    }

    public RecordGrant because(String text) {
        return new RecordGrant(recipientType, recipient, access, expiresAt, text);
    }
}
