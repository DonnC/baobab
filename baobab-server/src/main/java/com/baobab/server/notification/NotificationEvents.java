package com.baobab.server.notification;

import com.baobab.core.notification.NotificationEvent;
import com.baobab.core.notification.SystemEvents;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** The events apps and the framework declare, each with default wording that Notification Templates can replace. */
@Component
public class NotificationEvents {

    private final Map<String, NotificationEvent> events = new TreeMap<>();

    public NotificationEvents(ObjectProvider<NotificationEvent> declared) {
        register(NotificationEvent.of(SystemEvents.JOB_FAILED, "Background job failed").about("BackgroundJob")
                .describe("Sent to the person who started a background job when it fails.")
                .subject("{{ data.label }} failed")
                .body("<p>{{ data.label }} failed: {{ data.error }}</p>"));
        register(NotificationEvent.of(SystemEvents.IMPORT_FINISHED, "Import finished")
                .describe("Sent to the person who started an import when it finishes.")
                .subject("Import of {{ data.document_type }} {{ data.outcome }}")
                .body("<p>{{ data.imported }} of {{ data.total }} rows imported.</p>"));
        register(NotificationEvent.of(SystemEvents.REPORT_READY, "Report ready").about("Report")
                .describe("Sent to the person who exported a report when its file is ready.")
                .subject("{{ data.report }} is ready")
                .body("<p>Your {{ data.format }} export of {{ data.report }} is ready: {{ data.rows }} rows.</p>"));
        register(NotificationEvent.of(SystemEvents.PASSWORD_CHANGED, "Password changed").about("User")
                .describe("Sent to a person when their password changes, so they notice a change they did not make.")
                .subject("Your password was changed")
                .body("<p>The password for {{ data.email }} was changed {{ data.how }}. If this was not you, contact your administrator.</p>")
                .text("The password for {{ data.email }} was changed {{ data.how }}. If this was not you, contact your administrator.")
                .asMandatory());
        register(NotificationEvent.of(SystemEvents.PASSWORD_RESET, "Password reset link").channels("email")
                .describe("Sent by email to someone who asked to reset a forgotten password, with a link valid for 30 minutes.")
                .subject("Reset your password")
                .body("<p><a href=\"{{ data.link }}\">Choose a new password</a>. The link works once, for {{ data.minutes }} minutes.</p>")
                .text("Choose a new password here: {{ data.link }} The link works once, for {{ data.minutes }} minutes.")
                .asMandatory());
        register(NotificationEvent.of(SystemEvents.SITE_KEY, "Site key").channels("system", "email")
                .describe("Sent to System Managers when the site key is rotated, when stored secrets have been encrypted again, and when old keys are retired.")
                .subject("Site key: {{ data.step }}")
                .body("<p>{{ data.message }}</p>")
                .text("{{ data.message }}")
                .asMandatory());
        register(NotificationEvent.of(SystemEvents.BACKUP, "Backup").channels("system", "email")
                .describe("Sent to System Managers when a backup fails, or when old backups had to be removed early for space.")
                .subject("Backup: {{ data.step }}")
                .body("<p>{{ data.message }}</p>")
                .text("{{ data.message }}")
                .asMandatory());
        register(NotificationEvent.of(SystemEvents.RECORD_SHARED, "Record shared with you").channels("system", "email")
                .describe("Sent to the people a record is shared with. Not sent when a share is changed or removed.")
                .subject("{{ data.shared_by }} shared {{ data.record }} with you")
                .body("<p>{{ data.shared_by }} shared the {{ data.document_type }} {{ data.record }} with you. You can {{ data.can }} it.</p>"));
        register(NotificationEvent.of(SystemEvents.PRINTOUT, "Printout sent to you").channels("email")
                .describe("Sent from a record's Print dialog. Emails carry its PDF for people who may read the record.")
                .subject("{{ data.sent_by }} sent you {{ data.record }}")
                .body("<p>{{ data.sent_by }} sent you the {{ data.document_type }} {{ data.record }}.</p>"));
        register(NotificationEvent.of(SystemEvents.ANNOUNCEMENT, "Announcement").channels("system")
                .describe("An Announcement sent from Desk, shown as a banner at the top of Desk until it ends.")
                .subject("{{ data.subject }}")
                .body("<p>{{ data.message }}</p>"));
        register(NotificationEvent.of(SystemEvents.MENTIONED, "Someone mentioned you").channels("system", "email")
                .describe("Sent to the people a comment mentions, when they can open the record.")
                .subject("{{ data.mentioned_by }} mentioned you on {{ data.record }}")
                .body("<p>{{ data.text }}</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_WAITING, "Waiting for your approval").channels("system", "email")
                .describe("Sent to the approvers of a workflow step, and their delegates, when a request reaches it.")
                .subject("{{ data.record }} is waiting for your approval")
                .body("<p>The {{ data.document_type }} {{ data.record }} is at {{ data.state }} and waiting for your decision{{ data.due_text }}.</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_RETURNED, "Request returned to you").channels("system", "email")
                .describe("Sent to the maker when a reviewer returns their request.")
                .subject("{{ data.record }} was returned to you")
                .body("<p>{{ data.by }} returned the {{ data.document_type }} {{ data.record }}: {{ data.reason }}</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_APPROVED, "Request approved").channels("system", "email")
                .describe("Sent to the maker when their request is approved.")
                .subject("{{ data.record }} was approved")
                .body("<p>The {{ data.document_type }} {{ data.record }} was approved.</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_REJECTED, "Request rejected").channels("system", "email")
                .describe("Sent to the maker when their request is rejected.")
                .subject("{{ data.record }} was rejected")
                .body("<p>{{ data.by }} rejected the {{ data.document_type }} {{ data.record }}: {{ data.reason }}</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_REMINDER, "Approval due soon").channels("system", "email")
                .describe("Sent to the approvers still waiting on a step, the state's remind_before ahead of its due time.")
                .subject("{{ data.record }} is due{{ data.due_text }}")
                .body("<p>The {{ data.document_type }} {{ data.record }} at {{ data.state }} needs your decision{{ data.due_text }}.</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_OVERDUE, "Approval overdue").channels("system", "email")
                .describe("Sent when a step passes its due time: to the approvers still waiting and anyone the state's on_overdue names.")
                .subject("{{ data.record }} is overdue at {{ data.state }}")
                .body("<p>The {{ data.document_type }} {{ data.record }} has waited at {{ data.state }} since {{ data.since }} and is overdue.</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_LATE, "Someone in your team is late to decide").channels("system", "email")
                .describe("Sent to the superior of each approver who missed a step's due time, when the state's on_overdue has notify_superiors.")
                .subject("{{ data.record }} is late at {{ data.state }}")
                .body("<p>{{ data.late }} did not decide the {{ data.document_type }} {{ data.record }} at {{ data.state }} by {{ data.due }}.</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_REASSIGNED, "Approval reassigned").channels("system", "email")
                .describe("Sent to the approvers still waiting at a step when someone reassigns it.")
                .subject("{{ data.record }} was reassigned")
                .body("<p>{{ data.by }} gave the {{ data.document_type }} {{ data.record }} at {{ data.state }} to {{ data.to }}: {{ data.reason }}</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_ESCALATED, "Approval passed to you").channels("system", "email")
                .describe("Sent to the people who may now decide a step, after it was escalated or reassigned.")
                .subject("{{ data.record }} was passed to you")
                .body("<p>You may now decide the {{ data.document_type }} {{ data.record }} at {{ data.state }}: {{ data.reason }}</p>"));
        register(NotificationEvent.of(SystemEvents.WORKFLOW_HELD, "Request on hold or released").channels("system")
                .describe("Sent to the maker and approvers when a step is put on hold or released.")
                .subject("{{ data.record }} {{ data.what }}")
                .body("<p>The {{ data.document_type }} {{ data.record }} at {{ data.state }} {{ data.what }}: {{ data.reason }}</p>"));
        declared.orderedStream().forEach(this::register);
    }

    private void register(NotificationEvent event) {
        events.put(event.name(), event);
    }

    public Optional<NotificationEvent> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(events.get(name));
    }

    public List<NotificationEvent> all() {
        return List.copyOf(events.values());
    }
}
