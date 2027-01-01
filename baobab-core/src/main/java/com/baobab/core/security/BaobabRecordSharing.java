package com.baobab.core.security;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.RecordShare;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Shares records from app code. Use {@link com.baobab.core.Baobab#sharing()} or inject this bean.
 *
 * <p>Calls act as the current user and follow the same rules as Desk and REST: the document's share action, and
 * their own access to the record. For a share the app itself decides on, such as giving a reviewer the record they
 * were assigned, wrap the call in {@link com.baobab.core.Baobab#asSystem}. A share commits with the caller's
 * transaction.</p>
 */
public interface BaobabRecordSharing {

    /**
     * Shares a saved record, or changes the recipient's existing share of it. With {@link RecordGrant#as} it gives them
     * a relation to the record instead, kept apart from their plain share: one person can be reviewer and auditor.
     */
    RecordShare share(BaobabDocument record, RecordGrant grant);

    /**
     * Ends a relation a user or role (email, name or id) has to the record, such as reviewer. False when there was
     * none. Their plain share, and their other relations, are untouched.
     */
    boolean endRelation(BaobabDocument record, String userOrRole, String relation);
    /**
     * Moves a user or role from one relation to another in one step, such as an actioner who has decided becoming a
     * reviewer: {@code moveRelation(request, ann, "actioner", "reviewer")}. The new relation keeps the old one's end
     * date and reason. Fails when they did not hold {@code from}.
     */
    RecordShare moveRelation(BaobabDocument record, String userOrRole, String from, String to);
    /** The relations the current user, or a role they hold, has to this record now. */
    Set<String> myRelations(BaobabDocument record);
    /** Ends the share a user (email or id) has of the record. False when there was none; role shares are untouched. */
    boolean stopSharingWithUser(BaobabDocument record, String user);

    /** Ends the share a role (name or id) has of the record. False when there was none. */
    boolean stopSharingWithRole(BaobabDocument record, String role);

    /** Everyone the record is shared with, ended shares included. */
    List<RecordShare> shares(BaobabDocument record);

    /** Active users and roles matching {@code query}, for a screen that asks who to share this record with. */
    List<RecipientOption> recipients(BaobabDocument record, String query, int limit);

    /** Records shared with the current user or a role they hold, newest first. */
    List<SharedRecord> sharedWithMe(int limit, int offset);

    /** {@code description} is a user's email; pass {@code id} on as the recipient. */
    record RecipientOption(String recipientType, String id, String label, String description) {}

    record SharedRecord(String documentType, String documentLabel, String name, String title, String access, Instant expiresAt,
            String sharedBy, Instant sharedAt) {}
}
