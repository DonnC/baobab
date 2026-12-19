package com.baobab.core.security;

/** Shared User extension keys. Provider profile metadata cannot overwrite framework access fields. */
public final class BaobabUserFields {
    private BaobabUserFields() {}
    public static final String STATUS_ACTIVE = "Active";
    public static final String STATUS_DISABLED = "Disabled";
    public static final String STATUS_INVITED = "Invited";
    public static final String STATUS_LOCKED = "Locked";
    public static final String LOGIN_ENABLED = "login_enabled";
    public static final String IDENTITY_SOURCE = "identity_source";
    public static final String EXTERNAL_ID = "external_id";
    public static final String PROVIDER_DATA = "provider_data";
    public static final String LAST_SYNC_AT = "last_sync_at";
    public static final String LOCAL_AUTHORIZATION_USER_ID = "localAuthorizationUserId";
    public static final String MANAGE_AUTHENTICATION = "manage_authentication";
    public static final String SYNC_USERS = "sync_users";
}
