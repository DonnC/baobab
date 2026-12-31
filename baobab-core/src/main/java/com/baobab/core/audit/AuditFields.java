package com.baobab.core.audit;

/** Persisted AuditEvent vocabulary; shared by framework captures and custom apps. */
public final class AuditFields {
    public static final String AUTHENTICATION_SETTINGS_UPDATE = "security.authentication_settings.update";
    /** Site key rotation steps. */
    public static final String SITE_KEY_ROTATED = "security.site_key.rotated", SITE_KEY_RESEALED = "security.site_key.resealed",
            SITE_KEY_RETIRED = "security.site_key.retired";
    public static final String BACKUP_MADE = "security.backup.made", BACKUP_FAILED = "security.backup.failed";
    /** Saved sign-in settings put into use without a restart, after the person re-entered their password. */
    public static final String AUTHENTICATION_SETTINGS_APPLY = "security.authentication_settings.apply";
    private AuditFields() {}
    public static final String OCCURRED_AT = "occurred_at", CATEGORY = "category", ACTION = "action", OUTCOME = "outcome",
            INSTANCE = "instance", ACTOR = "actor", ACTOR_KIND = "actor_kind", INITIATOR = "initiator", SOURCE = "source",
            REFERENCE_TYPE = "reference_type", REFERENCE_ID = "reference_id", REFERENCE_NAME = "reference_name",
            REQUEST_ID = "request_id", EXTERNAL_REQUEST_ID = "external_request_id", OPERATION_ID = "operation_id",
            HTTP_METHOD = "http_method", REQUEST_PATH = "request_path", HTTP_STATUS = "http_status",
            CLIENT_IP = "client_ip", USER_AGENT = "user_agent", REASON_CODE = "reason_code",
            SCHEMA_VERSION = "schema_version", LABEL = "label", SESSION = "session_ref", DETAILS = "details",
            /** The Connected App a call came through: "Name (client id) · grant". */
            CONNECTED_APP = "connected_app";
    public static final String DOCUMENT_CREATED = "document.created", DOCUMENT_UPDATED = "document.updated", DOCUMENT_DELETED = "document.deleted";
    /** A final document was submitted, cancelled, or amended into a new draft. */
    public static final String DOCUMENT_SUBMITTED = "document.submitted", DOCUMENT_CANCELLED = "document.cancelled",
            DOCUMENT_AMENDED = "document.amended";
    /** Someone changed what a document is made of: its fields, naming or settings. */
    public static final String DOCUMENT_DESIGNED = "document.designed";
    public static final String FILE_DOWNLOAD = "file.download", FILE_CONTENT = "file.content", FILE_METADATA = "file.metadata";
    public static final String JOB_QUEUED = "job.queued", JOB_STARTED = "job.started", JOB_COMPLETED = "job.completed", JOB_FAILED = "job.failed";
    public static final String HTTP_REQUEST = "http.request", AUTH_LOGIN = "auth.login", AUTH_LOGOUT = "auth.logout",
            AUTH_PASSWORD_CHANGED = "auth.password.changed", AUTH_PASSWORD_RESET = "auth.password.reset";
    public static final String AUTH_REGISTER = "auth.register", AUTH_VERIFICATION = "auth.verification";
    public static final String USERS_SYNC = "users.sync", USERS_REFETCH = "users.refetch";
    public static final String USER_API_ROTATE = "users.api_credentials.rotate", USER_API_REVOKE = "users.api_credentials.revoke";
    /** Someone signed in to another application with their Baobab account, or took that back. */
    public static final String AUTH_APP_SIGN_IN = "auth.app.sign_in", AUTH_APP_WITHDRAWN = "auth.app.withdrawn",
            AUTH_APP_SIGN_INS_ENDED = "auth.app.sign_ins_ended";
    public static final String CONNECTED_APP_SECRET = "connected_apps.secret";
    public static final String RECORD_SHARED = "record.shared", RECORD_SHARE_CHANGED = "record.share.changed", RECORD_SHARE_REVOKED = "record.share.revoked";
    public static final String SECRET_STAGE = "secrets.stage";
    public static final String VERSION_RECORDED = "document.version.recorded";
    /** Events outside any workspace, such as a failed sign-in: an unauthenticated claim never names a workspace. */
    public static final String INSTALLATION_SCOPE = "__baobab_security__";
    public static final String DOCUMENT_VIEWED = "document.viewed", ACTIVITY_REPLAYED = "activity.replayed";
    /** The action a role needs to see what a person did. */
    public static final String REPLAY = "replay";
    public static final String READ_INSTALLATION = "read_installation";
    public static final String VERSION_ID = "version_id";
    public static final int DETAILS_MAX_BYTES = 16 * 1024;
}
