package com.baobab.core.utils;

import java.util.Set;

public final class BaobabConstants {

    private BaobabConstants() {
    } // Prevent instantiation

    // System Fields
    public static final String FIELD_ID = "id";
    public static final String FIELD_NAME = "name";
    public static final String FIELD_TENANT_ID = "tenant_id";
    public static final String FIELD_OWNER = "owner";
    public static final String FIELD_CREATED_AT = "created_at";
    public static final String FIELD_MODIFIED_AT = "modified_at";
    public static final String FIELD_CREATED_BY = "created_by";
    public static final String FIELD_MODIFIED_BY = "modified_by";
    public static final String FIELD_DOCSTATUS = "docstatus";
    public static final String FIELD_VERSION = "version";
    public static final String FIELD_ADDITIONAL_DATA = "additional_data";

    /** First address segments the server serves itself; no portal may start with one. */
    public static final Set<String> RESERVED_ADDRESSES = Set.of("api", "desk", "desk-ui", "login", "signup", "files", "actuator",
            "h2-console", "ws", "baobab-ws", "error", "swagger-ui", "v3", "sso", "oauth2", "connect", "userinfo", "mcp");

    /** Never returned by the API; change history records that they changed, not their values. */
    public static final Set<String> SECRET_FIELDS = Set.of("client_secret", "client_secret_hash", "previous_secret_hash");

    /** Fields an app adds to a document it does not own are named {@code custom_<app_id>_<field>}; no other field may start so. */
    public static final String CUSTOM_FIELD_PREFIX = "custom_";

    public static final class Customization {
        /** Where an app keeps its customizations: {@code <dir>/<Document>/<fieldname>.json} and {@code <section id>.section.json}. */
        public static final String SOURCE_DIRECTORY = "src/main/resources/baobab/customizations";
        public static final String DEPLOYED_DIRECTORY = "baobab/customizations";
        public static final String SECTION_SUFFIX = ".section.json";

        private Customization() {
        }

        /**
         * {@code custom_<app>_}: the start of every field an app adds to another document. App ids use hyphens
         * ({@code fvd-stock}), which column names cannot, so they become underscores ({@code custom_fvd_stock_}).
         */
        public static String fieldPrefix(String appId) {
            return CUSTOM_FIELD_PREFIX + appId.replace('-', '_') + "_";
        }
    }
    public static final String MASKED_VALUE = "********";

    // DocStatus Flags
    public static final int DOCSTATUS_DRAFT = 0;
    public static final int DOCSTATUS_SUBMITTED = 1;
    public static final int DOCSTATUS_CANCELLED = 2;

    // Job Statuses
    public static final String JOB_STATUS_QUEUED = "Queued";
    public static final String JOB_STATUS_RUNNING = "Running";
    public static final String JOB_STATUS_COMPLETED = "Completed";
    public static final String JOB_STATUS_FAILED = "Failed";

    // Common
    public static final String DEFAULT_TENANT = "default";
    public static final String DEFAULT_ACTOR = "baobab";
    public static final String HEADER_TENANT = "X-Baobab-Tenant";
    public static final String HEADER_ACTOR = "X-Baobab-Actor";
    public static final String HEADER_CLIENT_ID = "X-Baobab-Client-Id";
    public static final String HEADER_CLIENT_SECRET = "X-Baobab-Client-Secret";
    public static final String HEADER_AUDIT_ID = "X-Baobab-Audit-Id";
    public static final String HEADER_REQUEST_ID = "X-Baobab-Request-Id";

    public static final class Resources {
        public static final String USER = "User";
        public static final String COMMENT = "Comment";
        public static final String FILE = "File";
        public static final String VERSION = "Version";
        public static final String AUDIT_EVENT = "AuditEvent";
        public static final String WORKFLOW_ACTION = "WorkflowAction";
        public static final String WORKFLOW = "Workflow";
        public static final String WORKFLOW_INSTANCE = "WorkflowInstance";
        public static final String WORKFLOW_STEP = "WorkflowStep";
        public static final String WORKFLOW_STEP_POOL = "WorkflowStepPool";
        public static final String WORKFLOW_DELEGATION = "WorkflowDelegation";
        public static final String BACKGROUND_JOB = "BackgroundJob";
        public static final String CLIENT_SCRIPT = "ClientScript";
        public static final String INSTALLED_APP = "InstalledApp";
        public static final String INSTALLED_APP_EVENT = "InstalledAppEvent";
        public static final String ROLE = "Role";
        public static final String ROLE_PERMISSION = "RolePermission";
        public static final String USER_ROLE_ASSIGNMENT = "UserRoleAssignment";
        public static final String WEB_PAGE = "WebPage";
        public static final String PRINT_LAYOUT = "PrintLayout";
        public static final String LETTERHEAD = "Letterhead";
        public static final String REPORT = "Report";
        public static final String BRANDING = "Branding";
        public static final String AI_SETTINGS = "AiSettings";
        public static final String AI_CONVERSATION = "AiConversation";
        public static final String AI_MESSAGE = "AiMessage";
        public static final String NOTIFICATION_CHANNEL = "NotificationChannel";
        public static final String NOTIFICATION = "Notification";
        public static final String NOTIFICATION_DELIVERY = "NotificationDelivery";
        public static final String USER_NOTIFICATION = "UserNotification";
        public static final String NOTIFICATION_TEMPLATE = "NotificationTemplate";
        public static final String NOTIFICATION_RULE = "NotificationRule";
        public static final String CONNECTED_APP = "ConnectedApp";
        public static final String EMAIL_LAYOUT = "EmailLayout";
        public static final String SYSTEM_SETTINGS = "SystemSettings";
        public static final String ANNOUNCEMENT = "Announcement";
        public static final String NOTIFICATION_PREFERENCE = "NotificationPreference";
        public static final String EXCEPTION_LOG = "ExceptionLog";
        public static final String INTEGRATION_REQUEST = "IntegrationRequest";
        public static final String SCHEDULED_JOB = "ScheduledJob";
        public static final String REPORT_SCHEDULE = "ReportSchedule";
        public static final String SYSTEM_METRIC = "SystemMetric";
        public static final String RECORD_SHARE = "RecordShare";
        /** Changed copies of an app's home: the workspace's, and each person's. */
        public static final String APP_HOME = "AppHome";
        /** A bot from an app and its settings; registered from code. */
        public static final String BOT = "Bot";
        /** One run of a bot, and its steps: written by the bot engine only. */
        public static final String BOT_RUN = "BotRun";
        public static final String BOT_RUN_STEP = "BotRunStep";
        /** The site's backups: those kept at the destination and any queued, running or failed. Read from the destination, never stored twice. */
        public static final String BACKUP = "Backup";
        /** Execution/evidence records are written by services, never generic Desk/REST CRUD. */
        public static final Set<String> SERVER_MANAGED = Set.of(
                BACKGROUND_JOB, EXCEPTION_LOG, INTEGRATION_REQUEST, VERSION, SYSTEM_METRIC, AUDIT_EVENT,
                INSTALLED_APP, INSTALLED_APP_EVENT, WORKFLOW_INSTANCE, WORKFLOW_STEP, WORKFLOW_STEP_POOL, WORKFLOW_ACTION, BOT_RUN, BOT_RUN_STEP, BACKUP,
                AI_CONVERSATION, AI_MESSAGE, NOTIFICATION, NOTIFICATION_DELIVERY, USER_NOTIFICATION, RECORD_SHARE, APP_HOME);

        private Resources() {
        }
    }

    public static final class InstalledAppFields {
        public static final String APP_ID = "app_id";
        public static final String ARTIFACT_ID = "artifact_id";
        public static final String APP_NAME = "app_name";
        public static final String APP_LABEL = "app_label";
        public static final String PACKAGE_NAME = "package_name";
        public static final String APP_VERSION = "app_version";
        public static final String MANIFEST_VERSION = "manifest_version";
        public static final String AUTHOR = "author";
        public static final String AUTHOR_EMAIL = "author_email";
        public static final String DESCRIPTION = "description";
        public static final String ENABLED = "enabled";
        public static final String INSTALLED = "installed";
        public static final String INSTALL_ORDER = "install_order";
        public static final String EVENT_KEY = "event_key";
        public static final String EVENT_TYPE = "event_type";
        public static final String SOURCE = "source";
        public static final String PREVIOUS_STATE = "previous_state";
        public static final String CURRENT_STATE = "current_state";

        private InstalledAppFields() {
        }
    }

    public static final class InstalledAppEvents {
        public static final String INSTALLED = "INSTALLED";
        public static final String UPDATED = "UPDATED";
        public static final String ENABLED = "ENABLED";
        public static final String DISABLED = "DISABLED";
        public static final String UNINSTALLED = "UNINSTALLED";
        public static final String REORDERED = "REORDERED";
        public static final String SEED_DATA = "SEED_DATA";
        public static final String SAMPLE_DATA = "SAMPLE_DATA";
        public static final String SOURCE_SERVER_BOOTSTRAP = "server-bootstrap";
        /** Turned off or on while Baobab ran, through {@code Baobab.apps()}, REST or Desk. */
        public static final String SOURCE_RUNNING_SERVER = "running-server";
        public static final String SOURCE_CLI = "cli";

        private InstalledAppEvents() {
        }
    }

    public static final class Metadata {
        public static final String DYNAMIC_LINK_PREFIX = "field:";
        public static final String DOCUMENT_TYPE = "documentType";
        public static final String EVENT = "event";

        private Metadata() {
        }
    }

    public static final class RuntimeMode {
        public static final String BUILDER = "builder";
        public static final String LIVE = "live";
        public static final String CAPABILITY_AUTHORING_MUTATION = "authoring_mutation";

        private RuntimeMode() {
        }
    }

    public static final class CacheRegions {
        public static final String DOCUMENTS = "documents";
        public static final String CLIENT_SCRIPTS = "client-scripts";
        public static final String FILES = "files";
        /** A document's metadata (global; changes with its design or customizations). */
        public static final String METADATA_SCHEMA = "metadata.schema";
        /** A document's authoring record (global). */
        public static final String METADATA_AUTHORING = "metadata.authoring";
        /** A document's form runtime, built per tenant; a design change clears it. */
        public static final String METADATA_FORM_RUNTIME = "metadata.form-runtime";
        private CacheRegions() {
        }
    }

    public static final class Metrics {
        public static final String DOCUMENT_SAVE = "baobab.document.save";
        public static final String DOCUMENT_DELETE = "baobab.document.delete";
        public static final String DOCUMENT_GET = "baobab.document.get";
        public static final String DOCUMENT_LIST = "baobab.document.list";
        public static final String DB_SAVE = "baobab.db.save";
        public static final String DB_GET = "baobab.db.get";
        public static final String DB_LIST = "baobab.db.list";
        public static final String ROW_MORPH = "baobab.db.morph";
        public static final String HOOK_EXECUTION = "baobab.hook.execution";
        public static final String HOOK_FAILURE = "baobab.hook.failure";
        public static final String EXCEPTION_LOG_CAPTURE_FAILURE = "exception_log.capture_failure";
        public static final String AUDIT_CAPTURE_FAILURE = "baobab.audit.capture.failure";
        public static final String AUDIT_SAVE = "baobab.audit.save";

        /** Observations: timed, and traced when a tracer is installed. */
        public static final String JOB_OBSERVATION = "baobab.job";
        public static final String HOOK_OBSERVATION = "baobab.hook";
        public static final String NOTIFICATION_OBSERVATION = "baobab.notification";

        private Metrics() {
        }
    }

    public static final class Logging {
        public static final String MDC_REQUEST_ID = "requestId";
        public static final String MDC_TENANT = "tenant";
        public static final String MDC_ACTOR = "actor";
        public static final String MDC_ORIGIN = "baobabOrigin";
        public static final String ORIGIN_SERVER = "baobab-server";
        public static final String ORIGIN_CORE = "baobab-core";

        private Logging() {
        }
    }

    public static final class RealtimeDestinations {
        public static final String USER_NOTIFICATIONS = "/queue/notifications";
        public static final String DOCUMENT_EVENTS = "/topic/documents";
        public static final String TENANT_ACTIVITY_PREFIX = "/topic/tenant/";
        /** Records of a type were added, changed or deleted: only the type is named, so whoever shows them asks again. */
        public static final String DOCUMENTS_CHANGED = "documents.changed";

        private RealtimeDestinations() {
        }
    }

    public static final class RelationFields {
        public static final String PARENT_ID = "parent_id";
        public static final String PARENTTYPE = "parenttype";
        public static final String PARENTFIELD = "parentfield";
        public static final String IDX = "idx";

        private RelationFields() {
        }
    }

    public static final class CommentFields {
        public static final String TYPE = "comment_type";
        public static final String REFERENCE_TYPE = "reference_type";
        public static final String REFERENCE_ID = "reference_id";
        public static final String AUTHOR = "comment_by";
        public static final String CONTENT = "content";

        private CommentFields() {
        }
    }

    public static final class FileFields {
        public static final String FILE_NAME = "file_name";
        public static final String FILE_URL = "file_url";
        public static final String IS_PRIVATE = "is_private";
        public static final String ATTACHED_TO_TYPE = "attached_to_type";
        public static final String ATTACHED_TO_ID = "attached_to_id";
        public static final String STORAGE_PROVIDER = "storage_provider";
        public static final String STORAGE_PATH = "storage_path";
        public static final String CONTENT_TYPE = "content_type";
        public static final String FILE_SIZE = "file_size";
        public static final String FOLDER_PATH = "folder_path";
        public static final String ATTACHMENT_DRAFT_ID = "attachment_draft_id";
        public static final String ORIGINAL_FILE_NAME = "original_file_name";
        public static final String FIELD_DATA_GROUP = "files";

        private FileFields() {
        }
    }

    public static final class FileStorage {
        public static final String DEFAULT_PROVIDER = "filesystem";
        public static final String PUBLIC_ROUTE_PREFIX = "/files/public";
        public static final String PRIVATE_CONTENT_ROUTE_PREFIX = "/api/core/files";
        public static final String QUERY_PARAM_TENANT = "tenant";
        public static final String DEFAULT_FOLDER = "attachments";
        public static final String FORM_FIELD_FILE = "file";
        public static final String FORM_FIELD_DOCUMENT_TYPE = "documentType";
        public static final String FORM_FIELD_DOCUMENT_ID = "documentId";
        public static final String FORM_FIELD_ATTACHMENT_DRAFT_ID = "attachmentDraftId";
        public static final String FORM_FIELD_IS_PRIVATE = "isPrivate";
        public static final String FORM_FIELD_FOLDER_PATH = "folderPath";
        public static final String FORM_FIELD_STORAGE_PROVIDER = "storageProvider";
        public static final String SAVE_PAYLOAD_ATTACHMENT_DRAFT_ID = "__baobab_attachment_draft_id";

        private FileStorage() {
        }
    }

    public static final class WorkflowActionFields {
        public static final String REFERENCE_TYPE = "reference_type";
        public static final String REFERENCE_ID = "reference_id";
        public static final String CURRENT_STATE = "current_state";
        public static final String NEXT_STATE = "next_state";
        public static final String ACTION = "action";
        public static final String COMPLETED_BY = "completed_by";

        private WorkflowActionFields() {
        }
    }

    public static final class VersionFields {
        public static final String REFERENCE_TYPE = "ref_type";
        public static final String REFERENCE_ID = "ref_id";
        public static final String CHANGED_BY = "changed_by";
        public static final String CHANGES = "changes";
        public static final String DIFF_OLD = "old";
        public static final String DIFF_NEW = "new";

        private VersionFields() {
        }
    }

    public static final class JobFields {
        public static final String AUDIT_STARTED = "audit_started";
        public static final String STATUS = "status";
        /** Jobs in one queue take turns by lane; empty means the job's owner. */
        public static final String LANE = "lane";
        public static final String JOB_CLASS = "job_class";
        public static final String METHOD_NAME = "method_name";
        public static final String ARGUMENTS_JSON = "arguments_json";
        public static final String PROGRESS = "progress";
        public static final String ERROR_LOG = "error_log";
        public static final String QUEUE_NAME = "queue_name";
        public static final String LABEL = "label";
        public static final String REFERENCE_TYPE = "reference_type";
        public static final String REFERENCE_NAME = "reference_name";
        public static final String CHECKPOINT_JSON = "checkpoint_json";
        public static final String RESULT_JSON = "result_json";
        public static final String TIMEOUT_MILLIS = "timeout_millis";
        public static final String EXECUTION_MILLIS = "execution_millis";
        public static final String EXECUTION_TOKEN = "_execution_token";


        private JobFields() {
        }
    }

    public static final class ClientScriptFields {
        public static final String DOCUMENT_TYPE = "document_type";
        public static final String SCRIPT = "script";
        public static final String ENABLED = "enabled";
        public static final String SCRIPT_VERSION = "script_version";
        public static final String METADATA = "metadata";

        private ClientScriptFields() {
        }
    }

    public static final class ClientScriptEditor {
        public static final String PROVIDER = "vant-monaco";
        public static final String LANGUAGE = "javascript";
        public static final String RUNTIME_API = "frm";

        private ClientScriptEditor() {
        }
    }
}
