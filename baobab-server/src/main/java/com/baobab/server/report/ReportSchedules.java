package com.baobab.server.report;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobContext;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.job.JobQueues;
import com.baobab.core.job.JobResult;
import com.baobab.core.job.JobWorkload;
import com.baobab.core.job.ScheduledJobService;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.RawSqlMode;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.report.BaobabReporting.Format;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.RecordGrant;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabTimeUtils;
import com.baobab.core.utils.BaobabUpgradeMaintenance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Report schedules: a report exported on a schedule, as the person who last saved the schedule. Who gets the file is
 * up to Notification Rules on Report Schedule with the Report sent trigger, as for any other notice; the people they
 * reach get a Read share of the file for as long as exports are kept. With no such rule, the person it runs as is told. Due schedules are found once a minute across workspaces and claimed with a conditional
 * update, so each run starts once however many servers sweep.
 */
@Component(ReportSchedules.BEAN)
@com.baobab.core.controller.BaobabActions(document = BaobabConstants.Resources.REPORT_SCHEDULE, value = ReportSchedules.RUN_AS_WORKSPACE)
public class ReportSchedules {
    /**
     * The right to save a schedule that runs as the workspace: its report reads every record, and its file goes to
     * whoever the rules name, so it is granted on purpose in Role Permissions, like a rule's Send full printouts.
     */
    public static final String RUN_AS_WORKSPACE = "run_as_workspace";
    /** Runs as choices: the person in Saved by (the default), or the workspace. */
    static final String AS_PERSON = "The person who saves it";
    static final String AS_WORKSPACE = "The workspace";
    static final String BEAN = "baobabReportSchedules";
    static final String TYPE = BaobabConstants.Resources.REPORT_SCHEDULE;
    /** Pages of due schedules one tick reads at most; a schedule left over runs on the next tick. */
    private static final int MAX_ROUNDS = 50;
    private static final Logger LOG = LoggerFactory.getLogger(ReportSchedules.class);
    /** Kept by the server: a save can't set them. */
    private static final List<String> RUN_FIELDS = List.of("run_as", "next_run_at", "last_run_at", "last_status", "last_rows", "last_job");
    private static final List<String> DAYS = List.of("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday");

    private final ReportService reports;
    private final ReportExports exports;
    private final BaobabDB db;
    private final JdbcTemplate jdbc;
    private final BResourceRegistry registry;
    private final DocumentService<BaobabDocument> documents;
    private final JobManager jobs;
    private final JobQueues queues;
    private final BaobabSecurityService security;
    private final com.baobab.server.notification.NotificationRules rules;
    private final com.baobab.server.notification.NotificationRecipients people;
    private final ObjectMapper json;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.baobab.core.settings.BaobabSettingsProvider settings;

    /** The current workspace's time zone, in which schedules' times are read. */
    private java.time.ZoneId zone() {
        return settings == null ? java.time.ZoneId.systemDefault() : settings.current().regional().timeZone();
    }

    /** How long sent report files are kept: System Settings → Housekeeping in the main workspace, or the server's. */
    private int keepDays() {
        return settings == null ? keepDays : settings.of(BaobabConstants.DEFAULT_TENANT).housekeeping().reportFileDays();
    }

    private final int keepDays;

    @Value("${baobab.bootstrap.workspaceRoot:}")
    private String workspaceRoot = "";
    @Value("${baobab.scheduling.enabled:true}")
    private boolean schedulingEnabled = true;

    ReportSchedules(@Lazy ReportService reports, @Lazy ReportExports exports, BaobabDB db, JdbcTemplate jdbc, BResourceRegistry registry,
                    @Lazy DocumentService<BaobabDocument> documents, @Lazy JobManager jobs, JobQueues queues, @Lazy BaobabSecurityService security,
                    @Lazy com.baobab.server.notification.NotificationRules rules,
                    @Lazy com.baobab.server.notification.NotificationRecipients people, ObjectMapper json,
                    @Value("${baobab.reports.keep-files-days:30}") int keepDays) {
        this.reports = reports;
        this.exports = exports;
        this.db = db;
        this.jdbc = jdbc;
        this.registry = registry;
        this.documents = documents;
        this.jobs = jobs;
        this.queues = queues;
        this.security = security;
        this.rules = rules;
        this.people = people;
        this.json = json;
        this.keepDays = Math.max(1, keepDays);
    }

    // ------------------------------------------------------------------ saving

    /**
     * Checks a schedule as the person saving it, who becomes the one it runs as: they must be able to run and export
     * the report with these filter values. Works out the next run; the run fields keep their stored values.
     */
    @BaobabHook(resource = TYPE, event = HookEvent.BEFORE_SAVE)
    public void beforeSave(HookContext context) {
        BaobabDocument schedule = context.document();
        if (schedule == null) return;
        Map<String, Object> data = schedule.getData();
        BaobabDocument old = context.oldDocument();
        for (String field : RUN_FIELDS) {
            Object kept = old == null ? null : old.fieldValue(field);
            if (kept == null) data.remove(field);
            else data.put(field, kept);
        }
        if (text(data.get("title")).isEmpty()) throw new BaobabValidationException("Title: name the schedule.");
        String report = text(data.get("report"));
        if (report.isEmpty()) throw new BaobabValidationException("Report: choose the report to send.");
        ReportDefinition definition = reports.load(report);
        reports.requireExport(definition);
        reports.checked(definition, values(schedule.fieldValue("filter_values")));
        format(data.get("format"));
        String cron = cron(data);
        Instant next = ScheduledJobService.nextRun(cron, Instant.now(), zone());
        String scope = text(data.get("run_scope"));
        if (scope.isEmpty()) data.put("run_scope", scope = AS_PERSON);
        if (!AS_PERSON.equals(scope) && !AS_WORKSPACE.equals(scope))
            throw new BaobabValidationException("Runs as: choose " + AS_PERSON + " or " + AS_WORKSPACE + ".");
        // Any save of a schedule that runs as the workspace needs the right, not only the one that chose it: whoever
        // saves it decides what it sends.
        if (AS_WORKSPACE.equals(scope) && !context.systemMode() && !security.hasDocumentPermission(TYPE, RUN_AS_WORKSPACE))
            throw new com.baobab.core.exception.BaobabPermissionDeniedException(
                    "Runs as: running a schedule as the workspace needs the Run as workspace right on Report Schedule. Choose " + AS_PERSON + ", or ask an administrator to add the right to one of your roles.");
        if (!context.systemMode() && context.userId() != null) data.put("run_as", context.userId());
        if (text(data.get("run_as")).isEmpty()) throw new BaobabValidationException("A schedule runs as the person who saves it; save it as a person.");
        data.put("next_run_at", enabled(data.get("enabled")) ? next : null);
    }

    /** The cron expression a schedule's choices make, read in the workspace's time zone. */
    static String cron(Map<String, Object> data) {
        String frequency = text(data.get("frequency"));
        if ("Custom".equals(frequency)) {
            String cron = text(data.get("cron"));
            if (cron.isEmpty()) throw new BaobabValidationException("Cron: write when it runs, such as 0 0 7 * * MON-FRI.");
            return cron;
        }
        String at = text(data.get("at_time"));
        if (at.isEmpty()) at = "07:00";
        if (!at.matches("([01]\\d|2[0-3]):[0-5]\\d")) throw new BaobabValidationException("At: choose a time such as 07:00.");
        String time = "0 " + Integer.parseInt(at.substring(3)) + " " + Integer.parseInt(at.substring(0, 2));
        return switch (frequency.isEmpty() ? "Every day" : frequency) {
            case "Every day" -> time + " * * *";
            case "Every weekday" -> time + " * * MON-FRI";
            case "Every week" -> {
                String day = text(data.get("weekday"));
                if (!DAYS.contains(day)) throw new BaobabValidationException("On: choose a day of the week.");
                yield time + " * * " + day.substring(0, 3).toUpperCase(Locale.ROOT);
            }
            case "Every month" -> {
                int day = number(data.get("day_of_month"), 1);
                if (day < 1 || day > 28) throw new BaobabValidationException("On day: choose 1 to 28, so every month has it.");
                yield time + " " + day + " * *";
            }
            default -> throw new BaobabValidationException("Runs: choose Every day, Every weekday, Every week, Every month or Custom.");
        };
    }

    // ------------------------------------------------------------------ the sweep

    /** Once a minute: queues each due schedule's run, once, whichever server gets there first. */
    @Scheduled(cron = "${baobab.reports.schedule-cron:0 * * * * *}")
    public void sweep() {
        if (!schedulingEnabled || BaobabUpgradeMaintenance.isActive(Path.of(workspaceRoot))) return;
        Instant now = Instant.now();
        List<String> tenants;
        try {
            tenants = jdbc.queryForList("SELECT DISTINCT tenant_id FROM " + db.table(TYPE) + " WHERE enabled = ? AND next_run_at <= ?",
                    String.class, true, java.sql.Timestamp.from(now));
        } catch (RuntimeException unavailable) {
            LOG.debug("Report schedules not checked: {}", unavailable.getMessage());
            return;
        }
        for (String tenant : tenants) {
            try {
                TenantContext.runAs(TenantContext.system(tenant), () -> queueDue(now));
            } catch (RuntimeException failed) {
                LOG.warn("Report schedules of {} not queued: {}", tenant, failed.getMessage());
            }
        }
    }

    /** Queues the due schedules of the current workspace, a page at a time; returns how many were queued. */
    int queueDue(Instant now) {
        BResourceDefinition definition = registry.getRequired(TYPE);
        int queued = 0;
        // A schedule it queues moves its next run on, so the next read starts with the ones still due, until none are.
        // A schedule that can't be claimed (another server took it) also leaves the due set.
        for (int round = 0; round < MAX_ROUNDS; round++) {
            int page = com.baobab.core.persistence.BaobabPages.defaultSize();
            List<Map<String, Object>> due = db.getRawList(definition, List.of(
                    new FilterCriterion("enabled", SqlFilterOperator.EQ, true),
                    new FilterCriterion("next_run_at", SqlFilterOperator.LTE, now)), page, 0, RawSqlMode.PRIVILEGED, true);
            queued += queuePage(definition, due, now);
            if (due.size() < page) break;
        }
        return queued;
    }

    private int queuePage(BResourceDefinition definition, List<Map<String, Object>> due, Instant now) {
        int queued = 0;
        for (Map<String, Object> row : due) {
            String name = String.valueOf(row.get(BaobabConstants.FIELD_NAME));
            Object stored = row.get("next_run_at");
            Instant following;
            try {
                following = ScheduledJobService.nextRun(cron(row), now, zone());
            } catch (BaobabValidationException broken) {
                // Saved before a rule changed: stop it, and say why on the schedule.
                db.updateIf(definition, name, Map.of(), Map.of("enabled", false, "last_status", "Stopped: " + broken.getMessage()));
                forget(name);
                continue;
            }
            String title = text(row.get("title"));
            // Claimed and queued in one transaction: a stop between the two can no longer lose this run.
            java.util.function.Supplier<Boolean> claimAndQueue = () -> {
                boolean claimed = db.updateIf(definition, name, Map.of("next_run_at", BaobabTimeUtils.toInstant(stored)),
                        Map.of("next_run_at", following, "last_run_at", now, "last_status", "Queued"));
                if (!claimed) return false;
                String job = jobs.enqueue(BEAN, "run", Map.of("schedule", name), new JobOptions("Scheduled report " + (title.isEmpty() ? name : title),
                        JobWorkload.LONG, queues.reports(), null, TYPE, name));
                db.updateIf(definition, name, Map.of(), Map.of("last_job", jobId(job)));
                return true;
            };
            boolean claimed = transactions == null ? claimAndQueue.get() : Boolean.TRUE.equals(transactions.execute(status -> claimAndQueue.get()));
            if (!claimed) continue;
            forget(name);
            queued++;
        }
        return queued;
    }

    private org.springframework.transaction.support.TransactionTemplate transactions;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTransactions(org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.transactions = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------------ a run

    /** Starts a run now, for "Run now" and {@code Baobab.reports().runSchedule(name)}: as the caller, who must be able to change the schedule. */
    String runNow(String name) {
        if (!security.hasDocumentPermission(TYPE, "WRITE")) {
            throw new com.baobab.core.exception.BaobabPermissionDeniedException("Running a schedule now needs the right to change report schedules.");
        }
        BaobabDocument schedule = documents.getDocument(TYPE, name).orElseThrow(() -> new BaobabNotFoundException(TYPE, name));
        String title = text(schedule.fieldValue("title"));
        String job = jobs.enqueue(BEAN, "run", Map.of("schedule", schedule.getName()), new JobOptions("Scheduled report " + title + " (now)",
                JobWorkload.LONG, queues.reports(), null, TYPE, schedule.getName()));
        Baobab.asSystem(() -> {
            db.updateIf(registry.getRequired(TYPE), schedule.getName(), Map.of(), Map.of("last_status", "Queued", "last_job", jobId(job)));
            return null;
        });
        forget(schedule.getName());
        return job;
    }

    /** Runs listed by delivery() at most. */
    static final int MAX_RUNS_SHOWN = 50;
    static final String RAN = "report.schedule.ran";

    /**
     * Who the schedule's file goes to and how its last runs went, for someone who may read the schedule. Rules are
     * shown only to someone who may read Notification Rules; a run's file only to someone who may open it.
     */
    com.baobab.core.report.ScheduleDelivery delivery(String name, int runs) {
        BaobabDocument schedule = Baobab.get(TYPE, name).orElseThrow(() -> new BaobabNotFoundException(TYPE, name));
        List<com.baobab.core.document.NotificationRule> matched = Baobab.asSystem(() -> rules.reportSent(schedule));
        boolean seesRules = security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION_RULE, "READ");
        List<com.baobab.core.report.ScheduleDelivery.Rule> shown = seesRules ? matched.stream().map(rule ->
                new com.baobab.core.report.ScheduleDelivery.Rule(rule.getName(), text(rule.getRuleName()),
                        rules.recipients(rule).stream().map(recipient -> com.baobab.core.notification.Recipient.OWNER.equals(recipient.kind())
                                ? recipient.kind() : recipient.kind() + ":" + recipient.value()).toList(),
                        rule.getChannels() == null ? List.of() : List.copyOf(rule.getChannels()))).toList() : List.of();
        int limit = Math.max(1, Math.min(runs, MAX_RUNS_SHOWN));
        List<com.baobab.core.audit.ActivityStep> steps = Baobab.asSystem(() -> Baobab.activity().history(schedule, RAN, limit));
        List<com.baobab.core.report.ScheduleDelivery.Run> ran = steps.stream().map(step -> {
            Map<String, Object> details = step.details() == null ? Map.of() : step.details();
            String file = text(details.get("file"));
            // The file is listed only when the reader could open it: shared with them, or theirs.
            boolean opens = !file.isEmpty() && readable(file);
            Object rows = details.get("rows");
            String result = text(details.get("result"));
            if (result.isEmpty()) result = afterTitle(step.label(), text(schedule.fieldValue("title")));
            return new com.baobab.core.report.ScheduleDelivery.Run(step.at(), result,
                    rows instanceof Number number ? number.longValue() : null, opens ? file : null,
                    blankToNull(details.get("run_as")), blankToNull(details.get("run_scope")));
        }).toList();
        return new com.baobab.core.report.ScheduleDelivery(shown, seesRules ? 0 : matched.size(), ran);
    }

    private static boolean readable(String file) {
        try {
            return Baobab.get(BaobabConstants.Resources.FILE, file).isPresent();
        } catch (RuntimeException refused) {
            return false;
        }
    }

    /** Runs recorded before the result had its own detail: the label is "<title>: <result>". */
    private static String afterTitle(String label, String title) {
        String text = label == null ? "" : label;
        return !title.isEmpty() && text.startsWith(title + ": ") ? text.substring(title.length() + 2) : text;
    }

    private static String blankToNull(Object value) {
        String text = text(value);
        return text.isEmpty() ? null : text;
    }

    @BaobabJob(label = "Scheduled report", description = "Exports a report as the person who set up its schedule and sends the file to the schedule's people and roles.")
    public JobResult run(JobContext context) {
        String name = text(context.arguments().get("schedule"));
        BaobabDocument schedule = name.isEmpty() ? null : Baobab.asSystem(() -> documents.getDocument(TYPE, name)).orElse(null);
        if (schedule == null) return JobResult.json(Map.of("skipped", "The schedule was deleted."));
        BResourceDefinition definition = registry.getRequired(TYPE);
        Map<String, Object> data = schedule.getData();
        String runAs = text(schedule.fieldValue("run_as"));
        try {
            if (runAs.isEmpty()) throw new BaobabValidationException("Nobody has saved this schedule, so it has nobody to run as.");
            String report = text(schedule.fieldValue("report"));
            Format format = format(schedule.fieldValue("format"));
            Map<String, Object> values = values(schedule.fieldValue("filter_values"));
            boolean onlyWithRows = "Only when it has rows".equals(text(schedule.fieldValue("send_when")));
            ReportExports.Written[] written = {null};
            String[] reportTitle = {report};
            boolean asWorkspace = AS_WORKSPACE.equals(text(schedule.fieldValue("run_scope")));
            java.util.function.Supplier<JobResult> export = () -> {
                ReportDefinition loaded = reports.load(report);
                reports.requireExport(loaded);
                return exports.exportReport(context, report, format, values, (asRun, file) -> {
                    written[0] = file;
                    reportTitle[0] = asRun.title().isEmpty() ? "Report" : asRun.title();
                });
            };
            // The right is checked again on every run, as the person in Saved by: someone who lost it, or was disabled,
            // stops the schedule instead of receiving every record. callAsUser refuses a disabled person.
            if (asWorkspace && !security.callAsUser(context.tenant(), runAs,
                    () -> security.hasDocumentPermission(TYPE, RUN_AS_WORKSPACE)))
                throw new com.baobab.core.exception.BaobabPermissionDeniedException(runAs + " no longer has the Run as workspace right on Report Schedule,"
                        + " so this schedule did not run. Give the right back, or have someone who holds it save the schedule.");
            // As the workspace: every record, as the framework reads; otherwise as the person in Saved by.
            JobResult result = asWorkspace
                    ? security.callAsWorkspace(context.tenant(), export)
                    : security.callAsUser(context.tenant(), runAs, export);
            ReportExports.Written file = written[0];
            String status;
            if (onlyWithRows && file.rows() == 0) {
                status = "No rows, not sent";
            } else {
                status = send(schedule, reportTitle[0], file, runAs);
            }
            finish(definition, name, status, file.rows());
            String outcome = status;
            Baobab.asSystem(() -> {
                Baobab.activity().event(RAN).about(schedule).label(text(schedule.fieldValue("title")) + ": " + outcome)
                        .detail("result", outcome).detail("rows", file.rows()).detail("file", file.file().toString())
                        .detail("run_as", runAs).detail("run_scope", asWorkspace ? "workspace" : "person").record();
                return null;
            });
            return result;
        } catch (RuntimeException failed) {
            String reason = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage();
            finish(definition, name, "Failed: " + (reason.length() > 120 ? reason.substring(0, 117) + "..." : reason), null);
            throw failed;
        }
    }

    /**
     * Sends the run through each matching Report sent rule, after sharing the file with the people its recipients reach;
     * with no rule, tells the person it runs as. Returns the Last result words.
     */
    private String send(BaobabDocument schedule, String reportTitle, ReportExports.Written file, String runAs) {
        String link = "/api/core/files/" + file.file() + "/download";
        List<com.baobab.core.document.NotificationRule> matched = Baobab.asSystem(() -> rules.reportSent(schedule));
        if (matched.isEmpty()) {
            // A run as the workspace wrote the file as the framework; the person in Saved by is given it to open.
            if (AS_WORKSPACE.equals(text(schedule.fieldValue("run_scope")))) {
                Instant kept = Instant.now().plus(Duration.ofDays(keepDays()));
                Baobab.asSystem(() -> {
                    Baobab.get(BaobabConstants.Resources.FILE, file.file().toString()).ifPresent(stored ->
                            Baobab.sharing().share(stored, RecordGrant.user(runAs).until(kept).because("Scheduled report " + text(schedule.fieldValue("title")))));
                    return null;
                });
            }
            exports.notifyReady(runAs, null, reportTitle, file);
            return "Sent to " + runAs + " (no Notification Rule)";
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("report", reportTitle);
        data.put("schedule", text(schedule.fieldValue("title")));
        data.put("format", formatLabel(file.format()));
        data.put("rows", file.rows());
        Instant until = Instant.now().plus(Duration.ofDays(keepDays()));
        Set<String> users = new LinkedHashSet<>();
        Set<Object> roles = new LinkedHashSet<>();
        int sent = 0;
        for (var rule : matched) {
            try {
                Baobab.asSystem(() -> {
                    List<com.baobab.core.notification.Recipient> named = rules.recipients(rule);
                    BaobabDocument stored = Baobab.get(BaobabConstants.Resources.FILE, file.file().toString())
                            .orElseThrow(() -> new BaobabNotFoundException(BaobabConstants.Resources.FILE, file.file().toString()));
                    String because = "Scheduled report " + text(schedule.fieldValue("title"));
                    // A role gets one grant, however many people hold it; people named one by one get their own.
                    for (var recipient : named) {
                        if (!com.baobab.core.notification.Recipient.ROLE.equals(recipient.kind())) continue;
                        Object role = people.roleId(recipient.value());
                        if (roles.add(role)) Baobab.sharing().share(stored, RecordGrant.role(recipient.value()).until(until).because(because));
                    }
                    for (var person : people.resolve(named.stream().filter(recipient -> !com.baobab.core.notification.Recipient.ROLE.equals(recipient.kind())).toList(), schedule)) {
                        if (person.user() == null || !users.add(person.user())) continue;
                        Baobab.sharing().share(stored, RecordGrant.user(person.user()).until(until).because(because));
                    }
                    rules.sendReportSent(rule, schedule, data, link, "report-sent:" + rule.getRuleName() + ":" + file.file());
                    return null;
                });
                sent++;
            } catch (RuntimeException failed) {
                LOG.warn("Notification Rule {} could not send Report Schedule {}: {}", rule.getRuleName(), schedule.getName(), failed.getMessage());
            }
        }
        if (sent == 0) throw new BaobabValidationException("No Notification Rule could send it; see the server log.");
        // Each person once: the roles' people counted in the database, plus the people named who hold none of them.
        long reached = Baobab.asSystem(() -> {
            return people.countMembers(List.copyOf(roles), users.stream().map(String::toLowerCase).toList());
        });
        return "Sent by " + sent + (sent == 1 ? " rule" : " rules") + " to " + reached + (reached == 1 ? " person" : " people");
    }

    private void finish(BResourceDefinition definition, String name, String status, Long rows) {
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("last_status", status);
        if (rows != null) changes.put("last_rows", rows.intValue());
        Baobab.asSystem(() -> db.updateIf(definition, name, Map.of(), changes));
        forget(name);
    }

    /** A Link stores the record's id: the job's, for "Background job" on the schedule. */
    private Object jobId(String job) {
        return jobs.find(job).map(found -> (Object) found.getId()).orElse(null);
    }

    private void forget(String name) {
        documents.forgetCached(TYPE, name);
    }

    // ------------------------------------------------------------------ values

    @SuppressWarnings("unchecked")
    private Map<String, Object> values(Object value) {
        if (value == null || value instanceof String text && text.isBlank()) return Map.of();
        if (value instanceof Map<?, ?> map) return (Map<String, Object>) map;
        try {
            Object parsed = json.readValue(String.valueOf(value), Object.class);
            if (parsed instanceof Map<?, ?> map) return (Map<String, Object>) map;
        } catch (RuntimeException ignored) {
            // falls through to the message below
        }
        throw new BaobabValidationException("Filter values: write them as {\"status\": \"Open\"}, or leave them empty.");
    }

    static Format format(Object value) {
        return switch (text(value).isEmpty() ? "Excel" : text(value)) {
            case "Excel" -> Format.XLSX;
            case "CSV" -> Format.CSV;
            case "PDF" -> Format.PDF;
            default -> throw new BaobabValidationException("File: choose Excel, CSV or PDF.");
        };
    }

    private static String formatLabel(Format format) {
        return format == Format.XLSX ? "Excel" : format.name();
    }


    private static boolean enabled(Object value) {
        return value == null || Boolean.TRUE.equals(value) || "1".equals(String.valueOf(value)) || "true".equalsIgnoreCase(String.valueOf(value));
    }

    private static int number(Object value, int fallback) {
        if (value instanceof Number number) return number.intValue();
        try {
            return text(value).isEmpty() ? fallback : Integer.parseInt(text(value));
        } catch (NumberFormatException wrong) {
            return -1;
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
