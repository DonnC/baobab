package com.baobab.server.backup;

import com.baobab.core.Baobab;
import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.backup.BackupCatalog;
import com.baobab.core.backup.BackupDatabase;
import com.baobab.core.backup.BackupLog;
import com.baobab.core.backup.BackupManifest;
import com.baobab.core.backup.BackupWriter;
import com.baobab.core.backup.BaobabBackupDestination;
import com.baobab.core.backup.BaobabBackups;
import com.baobab.core.backup.FolderBackupDestination;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.generator.BaobabMigrationService;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobContext;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.job.JobResult;
import com.baobab.core.job.JobWorkload;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.progress.BaobabProgressTracker;
import com.baobab.core.security.BaobabSecretKeys;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.settings.BaobabSettings;
import com.baobab.core.settings.BaobabSettingsProvider;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.config.BaobabFileStorageProperties;
import com.baobab.server.config.BaobabWorkspaceLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The site's automatic backups. Every few minutes each server looks whether the day's backup is due (System Settings
 * → Backups in the main workspace says when); the first to claim that time slot queues it as a background job on the
 * long queue, so it runs once whatever the number of servers. The job writes one archive to the configured
 * destination, then removes backups past their keeping time. A failure, or too little space, tells System Managers.
 */
@Component(SiteBackups.BEAN)
public class SiteBackups implements BaobabBackups, ApplicationRunner {
    static final String BEAN = "siteBackups";
    private static final Logger log = LoggerFactory.getLogger(SiteBackups.class);
    private static final String QUEUED = "Queued", RUNNING = "Running", DONE = "Done", FAILED = "Failed", SKIPPED = "Skipped";
    private static final int RUNS_SHOWN = 20, BACKUPS_SHOWN = 60, RUNS_KEPT_DAYS = 400;

    private final JdbcTemplate jdbc;
    private final JobManager jobs;
    private final BaobabSecretKeys keys;
    private final BaobabSecurityService security;
    private final ObjectProvider<BaobabSettingsProvider> settings;
    private final AuditRecorder audit;
    private final DataSource dataSource;
    private final Environment environment;
    private final BaobabWorkspaceLocator locator;
    private final BaobabFileStorageProperties fileProperties;
    private final ObjectProvider<BaobabBackupDestination> destinations;

    public SiteBackups(JdbcTemplate jdbc, JobManager jobs, BaobabSecretKeys keys, BaobabSecurityService security,
                       ObjectProvider<BaobabSettingsProvider> settings, AuditRecorder audit, DataSource dataSource, Environment environment,
                       BaobabWorkspaceLocator locator, BaobabFileStorageProperties fileProperties, ObjectProvider<BaobabBackupDestination> destinations) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.keys = keys;
        this.security = security;
        this.settings = settings;
        this.audit = audit;
        this.dataSource = dataSource;
        this.environment = environment;
        this.locator = locator;
        this.fileProperties = fileProperties;
        this.destinations = destinations;
    }

    @Override
    public void run(ApplicationArguments args) {
        new BaobabMigrationService(jdbc.getDataSource()).executeClasspathMigrationIfChanged("framework:backups",
                "com/baobab/core/backup/backup-changelog.xml", getClass().getClassLoader());
    }

    // ---- the Java API ----

    @Override
    public Status status() {
        requireManager();
        BaobabSettings site = site();
        BaobabSettings.Backups chosen = site.backups();
        List<Stored> stored = new ArrayList<>();
        try {
            List<BackupManifest> all = BackupCatalog.read(destination());
            for (BackupManifest manifest : all.reversed().stream().limit(BACKUPS_SHOWN).toList()) {
                stored.add(new Stored(manifest.name(), manifest.createdAt(), manifest.archiveBytes(), manifest.database(), manifest.filesIncluded(),
                        manifest.filesFull(), manifest.filesInArchive(), manifest.encrypted(), manifest.needs(), manifest.trigger()));
            }
        } catch (IOException | RuntimeException unreadable) {
            log.warn("Backups at {} could not be listed: {}", describeDestination(), unreadable.getMessage());
        }
        List<Run> runs = jdbc.query("SELECT job_name, started_at, finished_at, status, archive, bytes, message, trigger_by, queued_at FROM baobab_backup_run"
                        + " WHERE status <> ? ORDER BY queued_at DESC FETCH FIRST " + RUNS_SHOWN + " ROWS ONLY",
                (row, index) -> new Run(row.getString(1), instant(row.getTimestamp(2), row.getTimestamp(9)), instant(row.getTimestamp(3), null),
                        row.getString(4), row.getString(5), row.getLong(6), row.getString(7), row.getString(8)), SKIPPED);
        boolean on = serverAllows() && chosen.enabled();
        return new Status(on, serverAllows(), describeDestination(), chosen.at(), site.regional().timeZone(), chosen.files(), chosen.keepDays(),
                chosen.keepAtLeast(), passphrase() != null, on ? nextSlot(chosen, site.regional().timeZone(), Instant.now()) : null, stored, runs);
    }

    /** One Backup record: a backup kept at the destination, or one queued, running or failed. */
    record BackupRecord(String name, Instant madeAt, String state, long bytes, String uploadedFiles, String madeBy,
                        boolean encrypted, List<String> needs, String message, String job) {
    }

    /**
     * Every backup kept at the destination, including those the command line made, then every backup queued, running
     * or failed in the last {@value #RUNS_KEPT_DAYS} days; newest first. Bounded by the keeping rules, not by how long
     * the site has run. The Backup document reads this.
     */
    List<BackupRecord> records() {
        requireManager();
        List<BackupRecord> records = new ArrayList<>();
        Map<String, String> jobsByArchive = new HashMap<>();
        List<BackupRecord> runs = jdbc.query("SELECT job_name, slot, started_at, queued_at, finished_at, status, archive, message, trigger_by FROM baobab_backup_run"
                        + " WHERE status <> ? ORDER BY queued_at DESC",
                (row, index) -> {
                    if (row.getString(7) != null && row.getString(1) != null) jobsByArchive.put(row.getString(7), row.getString(1));
                    return new BackupRecord(row.getString(1) != null ? row.getString(1) : row.getString(2), instant(row.getTimestamp(3), row.getTimestamp(4)),
                            row.getString(6), 0, null, by(row.getString(9)), false, List.of(), row.getString(8), row.getString(1));
                }, SKIPPED);
        try {
            for (BackupManifest manifest : BackupCatalog.read(destination())) {
                records.add(new BackupRecord(manifest.name(), manifest.createdAt(), "Kept", manifest.archiveBytes(),
                        !manifest.filesIncluded() ? "Not included" : manifest.filesFull() ? "All" : manifest.filesInArchive() + " changed",
                        by(manifest.trigger()), manifest.encrypted(), manifest.needs(), null, jobsByArchive.get(manifest.archive())));
            }
        } catch (IOException | RuntimeException unreadable) {
            log.warn("Backups at {} could not be listed: {}", describeDestination(), unreadable.getMessage());
        }
        runs.stream().filter(run -> !DONE.equals(run.state())).forEach(records::add);
        records.sort(Comparator.comparing(BackupRecord::madeAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return records;
    }

    private static String by(String trigger) {
        if (trigger == null || trigger.isBlank() || "command line".equalsIgnoreCase(trigger)) return "Command line";
        return "schedule".equals(trigger) ? "Schedule" : trigger;
    }

    private BaobabProgressTracker progress;

    /** The steps of a backup someone asked for, live in their Desk: {@code Baobab.progress("backup:<job>")}. */
    @Autowired(required = false)
    void setProgress(BaobabProgressTracker progress) {
        this.progress = progress;
    }

    @Override
    public String backUpNow() {
        requireManager();
        Integer active = jdbc.queryForObject("SELECT COUNT(*) FROM baobab_backup_run WHERE status IN (?, ?) AND queued_at > ?", Integer.class,
                QUEUED, RUNNING, Timestamp.from(Instant.now().minus(Duration.ofHours(12))));
        if (active != null && active > 0) throw new BaobabConflictException("A backup is already queued or running. Wait for it to finish.");
        String by = TenantContext.current().map(execution -> execution.userId()).orElse("system");
        return queue("asked-" + UUID.randomUUID(), by);
    }

    // ---- the schedule ----

    /** On each server: queues the day's backup once it is due, unless another server already has. */
    @Scheduled(cron = "${baobab.backup.check-cron:0 */5 * * * *}")
    public void queueDue() {
        if (!serverAllows()) return;
        try {
            BaobabSettings site = site();
            if (!site.backups().enabled()) return;
            Instant now = Instant.now();
            Instant slot = lastSlot(site.backups(), site.regional().timeZone(), now);
            String key = "scheduled-" + slot;
            Integer seen = jdbc.queryForObject("SELECT COUNT(*) FROM baobab_backup_run WHERE slot LIKE 'scheduled-%'", Integer.class);
            if (seen == null || seen == 0) {
                // A new site starts counting from now: its first backup is at the next time of day, not at once.
                claim(key, SKIPPED, "schedule");
                return;
            }
            if (claim(key, QUEUED, "schedule")) enqueue(key);
        } catch (RuntimeException failure) {
            // Before the tables exist, or the database is briefly away: the next check tries again.
            log.debug("Backup check skipped: {}", failure.getMessage());
        }
    }

    @BaobabJob(queue = "long", label = "Back up the site", timeoutMillis = 12 * 3600_000L,
            description = "Backs up the database, uploaded files and site keys to the backup destination, then removes backups past their keeping time.")
    public JobResult run(JobContext context) {
        String slot = String.valueOf(context.arguments().get("slot"));
        jdbc.update("UPDATE baobab_backup_run SET status = ?, started_at = ?, job_name = ? WHERE slot = ?", RUNNING, Timestamp.from(Instant.now()), context.name(), slot);
        String trigger = jdbc.queryForList("SELECT trigger_by FROM baobab_backup_run WHERE slot = ?", String.class, slot).stream().findFirst().orElse("schedule");
        BaobabSettings.Backups chosen = site().backups();
        BaobabBackupDestination destination = destination();
        // Asked for in Desk: that person watches the steps in their top bar. A scheduled backup has nobody watching.
        var shown = progress == null || "schedule".equals(trigger) ? null
                : progress.of("backup:" + context.name()).shownTo(trigger).start(chosen.files() ? 3 : 2, "Backing up the site");
        try {
            BackupDatabase database = database();
            BackupWriter writer = BackupWriter.to(destination).keys(keyring(), keys.current().map(BaobabSecretKeys.Key::id).orElse(null))
                    .passphrase(passphrase()).fullEveryDays(environment.getProperty("baobab.backup.full-every-days", Integer.class, 7))
                    .staging(locator.workspaceRoot().resolve(".baobab/staging")).trigger(trigger)
                    .log(new BackupLog() {
                        @Override public void say(String message) {
                            log.info(message);
                            if (shown != null) shown.say(message);
                        }
                        @Override public void warn(String message) { log.warn(message); }
                    })
                    .makeRoom(needed -> makeRoom(destination, needed, chosen.keepAtLeast()));
            if (database.isH2()) writer.h2(database, this::connection);
            else writer.postgres(database);
            if (chosen.files()) writer.files(locator.filesRoot(fileProperties.getRootPath()));
            BackupManifest made = writer.write();
            if (shown != null) shown.set(chosen.files() ? 2 : 1).say("Removing backups past their keeping time");
            int removed = expire(destination, chosen);
            if (shown != null) shown.finish("Backup saved: " + made.archive());
            jdbc.update("UPDATE baobab_backup_run SET status = ?, finished_at = ?, archive = ?, bytes = ?, message = ? WHERE slot = ?",
                    DONE, Timestamp.from(Instant.now()), made.archive(), made.archiveBytes(), removed > 0 ? removed + " old backup(s) removed." : null, slot);
            record(AuditFields.BACKUP_MADE, "Backup made", context.name(), Map.of("archive", made.archive(), "bytes", made.archiveBytes(),
                    "destination", destination.describe(), "files_full", made.filesFull()));
            forgetOldRuns();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("archive", made.archive());
            result.put("bytes", made.archiveBytes());
            result.put("files_in_archive", made.filesInArchive());
            result.put("files_total", made.filesTotal());
            result.put("removed", removed);
            return JobResult.json(result);
        } catch (RuntimeException failure) {
            String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            jdbc.update("UPDATE baobab_backup_run SET status = ?, finished_at = ?, message = ? WHERE slot = ?",
                    FAILED, Timestamp.from(Instant.now()), message.length() > 1000 ? message.substring(0, 1000) : message, slot);
            if (shown != null) shown.fail("The backup failed: " + message);
            record(AuditFields.BACKUP_FAILED, "Backup failed", context.name(), Map.of("destination", destination.describe(), "reason", message));
            tell("failed", "The backup to " + destination.describe() + " failed: " + message);
            throw failure;
        }
    }

    /** When space is short: removes the oldest backups that may go, until there is room. */
    private void makeRoom(BaobabBackupDestination destination, long needed, int keepAtLeast) {
        try {
            long free = destination.usableSpace();
            List<BackupManifest> chosen = BackupCatalog.toFree(BackupCatalog.read(destination), needed - Math.max(0, free), keepAtLeast);
            for (BackupManifest backup : chosen) BackupCatalog.delete(destination, backup);
            if (!chosen.isEmpty()) {
                tell("space", "There was too little space at " + destination.describe() + " for the backup, so the " + chosen.size()
                        + " oldest backup(s) that could go were removed early.");
            }
        } catch (IOException failure) {
            log.warn("Could not remove old backups to make room: {}", failure.getMessage());
        }
    }

    private int expire(BaobabBackupDestination destination, BaobabSettings.Backups chosen) {
        try {
            List<BackupManifest> expired = BackupCatalog.expired(BackupCatalog.read(destination), chosen.keepDays(), chosen.keepAtLeast(), Instant.now());
            for (BackupManifest backup : expired) BackupCatalog.delete(destination, backup);
            return expired.size();
        } catch (IOException failure) {
            log.warn("Could not remove backups past their keeping time: {}", failure.getMessage());
            return 0;
        }
    }

    private String queue(String slot, String by) {
        if (!claim(slot, QUEUED, by)) throw new BaobabConflictException("That backup is already queued.");
        return enqueue(slot);
    }

    private boolean claim(String slot, String status, String by) {
        try {
            jdbc.update("INSERT INTO baobab_backup_run (slot, status, trigger_by, queued_at) VALUES (?, ?, ?, ?)", slot, status, by, Timestamp.from(Instant.now()));
            return true;
        } catch (DuplicateKeyException taken) {
            return false;
        }
    }

    private String enqueue(String slot) {
        String job = TenantContext.callAs(TenantContext.system(BaobabConstants.DEFAULT_TENANT), () -> jobs.enqueue(BEAN, "run", Map.of("slot", slot),
                JobOptions.builder().label("Back up the site").workload(JobWorkload.LONG).timeout(Duration.ofHours(12)).build()));
        jdbc.update("UPDATE baobab_backup_run SET job_name = ? WHERE slot = ?", job, slot);
        return job;
    }

    private void forgetOldRuns() {
        jdbc.update("DELETE FROM baobab_backup_run WHERE queued_at < ? AND status <> ?", Timestamp.from(Instant.now().minus(Duration.ofDays(RUNS_KEPT_DAYS))), QUEUED);
    }

    /** The latest time of day that has passed, as an instant. */
    static Instant lastSlot(BaobabSettings.Backups chosen, ZoneId zone, Instant now) {
        ZonedDateTime today = LocalDate.ofInstant(now, zone).atTime(chosen.at()).atZone(zone);
        return (today.toInstant().isAfter(now) ? today.minusDays(1) : today).toInstant();
    }

    static Instant nextSlot(BaobabSettings.Backups chosen, ZoneId zone, Instant now) {
        return lastSlot(chosen, zone, now).atZone(zone).plusDays(1).toInstant();
    }

    // ---- what the server is configured with ----

    private boolean serverAllows() {
        return environment.getProperty("baobab.backup.enabled", Boolean.class, true);
    }

    BaobabBackupDestination destination() {
        String name = environment.getProperty("baobab.backup.destination", FolderBackupDestination.NAME);
        if (FolderBackupDestination.NAME.equals(name)) {
            String folder = environment.getProperty("baobab.backup.folder", ".baobab/backups");
            Path path = Path.of(folder);
            return new FolderBackupDestination(path.isAbsolute() ? path : locator.workspaceRoot().resolve(path));
        }
        return destinations.orderedStream().filter(destination -> destination.name().equals(name)).findFirst()
                .orElseThrow(() -> new BaobabConfigurationException("baobab.backup.destination is " + name + ", but no installed app provides a backup destination of that name."));
    }

    private String describeDestination() {
        try {
            return destination().describe();
        } catch (RuntimeException unknown) {
            return environment.getProperty("baobab.backup.destination", FolderBackupDestination.NAME);
        }
    }

    private char[] passphrase() {
        String value = environment.getProperty("baobab.backup.passphrase", "");
        return value.isEmpty() ? null : value.toCharArray();
    }

    private BackupDatabase database() {
        String url = locator.resolveJdbcUrl(environment.getProperty("baobab.datasource.url", ""));
        return new BackupDatabase(url, environment.getProperty("baobab.datasource.username", ""), environment.getProperty("baobab.datasource.password", ""));
    }

    private Connection connection() {
        try {
            return dataSource.getConnection();
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Cannot open the database: " + error.getMessage(), error);
        }
    }

    /** Every key the site holds, as base64 text by id: backups carry them so restored secrets still open. */
    private Map<String, String> keyring() {
        Map<String, String> ring = new LinkedHashMap<>();
        keys.current().ifPresent(key -> ring.put(key.id(), Base64.getEncoder().encodeToString(key.material())));
        for (String id : keys.ids().stream().sorted(Comparator.naturalOrder()).toList()) {
            keys.find(id).ifPresent(key -> ring.putIfAbsent(id, Base64.getEncoder().encodeToString(key.material())));
        }
        return ring;
    }

    private BaobabSettings site() {
        BaobabSettingsProvider provider = settings.getIfAvailable();
        return provider == null ? new BaobabSettings(BaobabSettings.Regional.defaults(), null, null, null, null) : provider.of(BaobabConstants.DEFAULT_TENANT);
    }

    void requireManager() {
        var snapshot = security.currentSnapshot();
        if (snapshot.systemMode()) return;
        if (!snapshot.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                || !BaobabConstants.DEFAULT_TENANT.equals(TenantContext.requireTenantId())) {
            throw new BaobabPermissionDeniedException("Only a System Manager of the main workspace can manage backups: a backup holds every workspace.");
        }
    }

    private void record(String action, String label, String job, Map<String, ?> details) {
        try {
            TenantContext.runAs(TenantContext.system(BaobabConstants.DEFAULT_TENANT), () -> audit.record(AuditEventRequest.builder().action(action)
                    .category(AuditCategory.SECURITY).label(label).referenceType(BaobabConstants.Resources.BACKGROUND_JOB).referenceId(job).referenceName(job)
                    .source("backups").details(new LinkedHashMap<>(details)).build()));
        } catch (RuntimeException failure) {
            log.warn("Backup audit not recorded: {}", failure.getClass().getSimpleName());
        }
    }

    private void tell(String step, String message) {
        try {
            TenantContext.runAs(TenantContext.system(BaobabConstants.DEFAULT_TENANT), () -> Baobab.notify(SystemEvents.BACKUP)
                    .to(Recipient.role(BaobabSecurityService.ROLE_SYSTEM_MANAGER)).data("step", step).data("message", message).mandatory().send());
        } catch (RuntimeException failure) {
            log.warn("Backup notice not sent: {}", failure.getClass().getSimpleName());
        }
    }

    private static Instant instant(Timestamp value, Timestamp otherwise) {
        return value != null ? value.toInstant() : otherwise != null ? otherwise.toInstant() : null;
    }
}
