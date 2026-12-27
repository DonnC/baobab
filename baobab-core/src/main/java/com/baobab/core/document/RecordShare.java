package com.baobab.core.document;

import java.time.Instant;

/** One record given to one user or role, to read or to edit. The sharing commands write it; removing it ends the access. */
public class RecordShare extends _RecordShare {
    public static final String REF_TYPE = "ref_type";
    public static final String REF_ID = "ref_id";
    public static final String RECIPIENT_ID = "recipient_id";
    public static final String ACCESS = "access";
    public static final String EXPIRES_AT = "expires_at";
    public static final String SHARED_BY = "shared_by";

    public static final String READ = "Read";
    public static final String EDIT = "Edit";

    public static final String USER = "User";
    public static final String ROLE = "Role";

    public boolean expired() {
        return getExpiresAt() != null && !getExpiresAt().isAfter(Instant.now());
    }
}
