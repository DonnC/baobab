package com.baobab.core.security;

import com.baobab.core.document.RecordShare;

import java.time.Instant;

/**
 * Who gets a record and what they may do with it: {@code RecordGrant.user("ana@example.org").edit().until(friday)}.
 *
 * <p>{@link #as} gives them a part in the record instead of a plain share:
 * {@code RecordGrant.user("ana@example.org").as("reviewer")}. They can open it, and the document's relation rules
 * ({@code baobab/relations/<Document>.relations.json}) say what a reviewer may do at each stage.</p>
 *
 * @param recipient a user's email or id, or a role's name or id
 * @param access    Read (also when null) or Edit
 * @param expiresAt when it ends, or null for no end
 * @param relation  the part they play in the record, such as reviewer, or null for a plain share
 */
public record RecordGrant(String recipientType, String recipient, String access, Instant expiresAt, String reason, String relation) {

    public RecordGrant(String recipientType, String recipient, String access, Instant expiresAt, String reason) {
        this(recipientType, recipient, access, expiresAt, reason, null);
    }

    /** Lets one user open the record. */
    public static RecordGrant user(String emailOrId) {
        return new RecordGrant(RecordShare.USER, emailOrId, RecordShare.READ, null, null, null);
    }

    /** Lets everyone who holds the role open the record. */
    public static RecordGrant role(String nameOrId) {
        return new RecordGrant(RecordShare.ROLE, nameOrId, RecordShare.READ, null, null, null);
    }

    /** Lets them change it too. */
    public RecordGrant edit() {
        return new RecordGrant(recipientType, recipient, RecordShare.EDIT, expiresAt, reason, relation);
    }

    public RecordGrant until(Instant end) {
        return new RecordGrant(recipientType, recipient, access, end, reason, relation);
    }

    public RecordGrant because(String text) {
        return new RecordGrant(recipientType, recipient, access, expiresAt, text, relation);
    }

    /** Gives them a part in this record, such as reviewer, which the document's relation rules declare. */
    public RecordGrant as(String relationName) {
        return new RecordGrant(recipientType, recipient, access, expiresAt, reason, relationName);
    }
}
