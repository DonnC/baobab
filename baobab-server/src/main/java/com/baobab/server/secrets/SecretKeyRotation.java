package com.baobab.server.secrets;

import com.baobab.core.Baobab;
import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobContext;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.job.JobResult;
import com.baobab.core.job.JobWorkload;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.security.BaobabKeyRotation;
import com.baobab.core.security.BaobabSecretKeys;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import java.util.HashSet;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Rotates the site key. A new key encrypts new values at once; the job here then opens every stored secret with the
 * key that sealed it and seals it again with the current key, page by page, across all workspaces: Secret fields in
 * columns and extra data, their table rows, and the sign-in signing keys. Version history never holds secret values.
 * It repeats until nothing still uses an old key (another server may have written with it before noticing), then
 * stops requiring those keys at start. Retiring moves their files out of the key folder.
 */
@Component
public class SecretKeyRotation implements BaobabKeyRotation {
    static final String BEAN = "secretKeyRotation";
    private static final Logger log = LoggerFactory.getLogger(SecretKeyRotation.class);
    private static int page() {
        return BaobabPages.defaultSize();
    }
    private static final int PASSES = 5;

    private final JdbcTemplate jdbc;
    private final BaobabSecretKeys keys;
    private final BaobabSecrets secrets;
    private final BResourceRegistry registry;
    private final BaobabSqlDialect dialect;
    private final JobManager jobs;
    private final AuditRecorder audit;
    private final BaobabSecurityService security;

    public SecretKeyRotation(JdbcTemplate jdbc, BaobabSecretKeys keys, BaobabSecrets secrets, BResourceRegistry registry,
                             BaobabListQueryPlanner planner, JobManager jobs, AuditRecorder audit, BaobabSecurityService security) {
        this.security = security;
        this.jdbc = jdbc;
        this.keys = keys;
        this.secrets = secrets;
        this.registry = registry;
        this.dialect = planner.sqlDialect();
        this.jobs = jobs;
        this.audit = audit;
    }

    @Override
    public Status status() {
        requireManager();
        String current = keys.current().map(BaobabSecretKeys.Key::id).orElse(null);
        Set<String> used = Set.copyOf(jdbc.queryForList("SELECT key_id FROM baobab_secret_key", String.class));
        List<KeyState> states = new ArrayList<>();
        for (String id : new TreeSet<>(keys.ids())) {
            states.add(new KeyState(id, id.equals(current), id.equals(current) || used.contains(id)));
        }
        states.sort((a, b) -> Boolean.compare(b.current(), a.current()));
        List<Rotation> latest = jdbc.query("SELECT job_name, rotated_at, from_key, to_key, rotated_by FROM baobab_secret_key_rotation"
                        + " ORDER BY rotated_at DESC FETCH FIRST 1 ROWS ONLY",
                (row, index) -> new Rotation(row.getString(1), row.getTimestamp(2).toInstant(), row.getString(3), row.getString(4), row.getString(5)));
        return new Status(current, keys.describe(), keys.rotatable(), List.copyOf(states), latest.isEmpty() ? null : latest.get(0));
    }

    @Override
    public synchronized String rotate() {
        requireManager();
        Status before = status();
        if (before.latest() != null && running(before.latest().job()))
            throw new BaobabConflictException("A key rotation is still encrypting stored secrets. Wait for it to finish.");
        String from = before.currentKey();
        String to = keys.rotatable() ? keys.rotate().id() : from;
        String by = TenantContext.requireCurrent().userId();
        String job = jobs.enqueue(BEAN, "reseal", Map.of("rotated_at", Instant.now().toEpochMilli()),
                JobOptions.builder().label("Encrypt secrets with the new site key").workload(JobWorkload.LONG)
                        .timeout(Duration.ofHours(4)).build());
        jdbc.update("INSERT INTO baobab_secret_key_rotation (job_name, rotated_at, from_key, to_key, rotated_by) VALUES (?, ?, ?, ?, ?)",
                job, Timestamp.from(Instant.now()), from, to, by);
        String message = keys.rotatable()
                ? "A new site key (" + to + ") now encrypts new secrets. Stored secrets are being encrypted with it in the background; the old key (" + from + ") still opens them meanwhile."
                : "Stored secrets are being encrypted with the site key supplied by the deployment (" + to + ").";
        record(AuditFields.SITE_KEY_ROTATED, "Site key rotated", job, Map.of("from_key", from, "to_key", to));
        tell("rotated", message);
        return job;
    }

    /** Opens every stored secret sealed with another key and seals it with the current one. */
    @BaobabJob(queue = "long", label = "Encrypt secrets with the new site key", timeoutMillis = 4 * 3600_000L)
    public JobResult reseal(JobContext context) {
        // Other servers sharing the key folder pick up the new key within this time; wait so they stop using the old one.
        Object at = context.arguments().get("rotated_at");
        long wait = (at instanceof Number rotated ? rotated.longValue() : 0) + 2 * SiteSecretKeys.RELOAD_MILLIS + 5000 - System.currentTimeMillis();
        if (wait > 0) {
            try { Thread.sleep(wait); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return JobResult.json(Map.of("stopped", true)); }
        }
        Map<String, Object> result = resealAll(context::checkActive);
        record(AuditFields.SITE_KEY_RESEALED, "Stored secrets encrypted with the site key", context.name(), result);
        tell("secrets encrypted again", (String) result.remove("message"));
        return JobResult.json(result);
    }

    /** The job's work: every stored secret onto the current key, then old keys nobody uses stop being required at start. */
    Map<String, Object> resealAll(Runnable check) {
        String current = secrets.currentKeyId();
        int resealed = 0;
        Map<String, Integer> left = Map.of();
        for (int pass = 0; pass < PASSES; pass++) {
            Counter counter = new Counter(current, check);
            walk(counter);
            resealed += counter.resealed;
            left = counter.left;
            if (left.isEmpty()) break;
        }
        // Old keys nothing uses any more are no longer required at start; retiring their files is a separate step.
        Set<String> stillUsed = new HashSet<>(left.keySet());
        stillUsed.add(current);
        for (String id : jdbc.queryForList("SELECT key_id FROM baobab_secret_key", String.class)) {
            if (!stillUsed.contains(id)) jdbc.update("DELETE FROM baobab_secret_key WHERE key_id = ?", id);
        }
        jdbc.update("INSERT INTO baobab_secret_key (key_id, first_used_at) SELECT ?, ? WHERE NOT EXISTS (SELECT 1 FROM baobab_secret_key WHERE key_id = ?)",
                current, Timestamp.from(Instant.now()), current);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("resealed", resealed);
        result.put("current_key", current);
        result.put("still_on_old_keys", left);
        String message = left.isEmpty()
                ? resealed + " stored secrets now use the site key " + current + ". Old keys are no longer needed by this database; retire them to take them out of the key folder."
                : resealed + " stored secrets were encrypted again, but " + left.values().stream().mapToInt(Integer::intValue).sum()
                        + " still use old keys " + left.keySet() + " and could not be opened or changed. Keep those keys; see the job for details.";
        log.info("Site key rotation: {}", message);
        result.put("message", message);
        return result;
    }

    @Override
    public synchronized List<String> retire() {
        requireManager();
        Status status = status();
        if (status.latest() != null && running(status.latest().job()))
            throw new BaobabConflictException("A key rotation is still encrypting stored secrets. Retire old keys once it has finished.");
        List<String> unused = status.keys().stream().filter(key -> !key.inUse()).map(KeyState::id).toList();
        List<String> retired = keys.retire(unused);
        if (!retired.isEmpty()) {
            record(AuditFields.SITE_KEY_RETIRED, "Old site keys retired", null, Map.of("keys", retired));
            tell("old keys retired", "The keys " + retired + " were moved to the key folder's retired/ folder: no stored secret uses them, and servers"
                    + " stop loading them at their next start. Keep them with your old backups, or delete them if a key was exposed.");
        }
        return retired;
    }

    private boolean running(String job) {
        return job != null && jobs.find(job).map(found -> !Set.of(BaobabConstants.JOB_STATUS_COMPLETED, BaobabConstants.JOB_STATUS_FAILED)
                .contains(found.getStatus())).orElse(false);
    }

    private void requireManager() {
        var snapshot = security.currentSnapshot();
        if (snapshot.systemMode()) return;   // trusted server code
        if (!snapshot.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                || !BaobabConstants.DEFAULT_TENANT.equals(TenantContext.requireTenantId())) {
            throw new BaobabPermissionDeniedException("Only a System Manager of the main workspace can manage the site key.");
        }
    }

    private void record(String action, String label, String job, Map<String, ?> details) {
        audit.record(AuditEventRequest.builder().action(action).category(AuditCategory.SECURITY).label(label)
                .referenceType(job == null ? null : BaobabConstants.Resources.BACKGROUND_JOB).referenceId(job).referenceName(job)
                .source("secrets").details(new LinkedHashMap<>(details)).build());
    }

    private void tell(String step, String message) {
        try {
            Baobab.notify(SystemEvents.SITE_KEY).to(Recipient.role(BaobabSecurityService.ROLE_SYSTEM_MANAGER))
                    .data("step", step).data("message", message).mandatory().send();
        } catch (RuntimeException failure) {
            log.warn("Site key notice not sent: {}", failure.getClass().getSimpleName());
        }
    }

    // ---- walking every stored secret ----

    /** Re-seals values sealed with another key, and counts the ones it cannot (their key is missing or they were changed). */
    private final class Counter {
        final String current;
        final Runnable check;
        int resealed;
        final Map<String, Integer> left = new TreeMap<>();

        Counter(String current, Runnable check) { this.current = current; this.check = check; }

        /** The new sealed value, or null to leave it. */
        String reseal(String value, String tenant, String documentType, Object id, String field) {
            if (!BaobabSecrets.isSealed(value) || value.startsWith(BaobabSecrets.PREFIX + current + ":")) return null;
            try {
                String plain = secrets.reveal(value, tenant, documentType, id, field);
                resealed++;
                return secrets.seal(plain, tenant, documentType, id, field);
            } catch (RuntimeException unreadable) {
                String key = value.substring(BaobabSecrets.PREFIX.length()).split(":", 2)[0];
                left.merge(key, 1, Integer::sum);
                return null;
            }
        }
    }

    private void walk(Counter counter) {
        Set<String> childTypes = new TreeSet<>();
        registry.listAll().forEach(definition -> definition.fields().stream()
                .filter(field -> field.fieldtype() == BFieldType.TABLE && field.options() != null)
                .forEach(field -> childTypes.add(field.options())));
        for (BResourceDefinition definition : registry.listAll()) {
            if (definition.tableName() == null || definition.tableName().isBlank() || definition.virtualDocument()) continue;
            if (childTypes.contains(definition.resourceName())) continue;
            for (BFieldDefinition field : definition.fields()) {
                counter.check.run();
                if (field.fieldtype() == BFieldType.SECRET) {
                    if (field.storage() == FieldStorage.PHYSICAL) {
                        column(definition, definition.tableName(), field.fieldname(), null, row -> new Object[] {row[1], definition.resourceName(), row[0], field.fieldname()}, counter);
                    } else {
                        json(definition.tableName(), field.fieldname(), null, row -> new Object[] {row[1], definition.resourceName(), row[0], field.fieldname()}, counter);
                    }
                } else if (field.fieldtype() == BFieldType.TABLE && field.options() != null) {
                    BResourceDefinition child = registry.find(field.options()).orElse(null);
                    if (child == null || child.tableName() == null || child.tableName().isBlank()) continue;
                    for (BFieldDefinition column : child.fields()) {
                        if (column.fieldtype() != BFieldType.SECRET) continue;
                        String bound = field.fieldname() + "." + column.fieldname();
                        String[] scope = {definition.resourceName(), field.fieldname()};
                        if (column.storage() == FieldStorage.PHYSICAL) {
                            column(child, child.tableName(), column.fieldname(), scope, row -> new Object[] {row[1], definition.resourceName(), row[2], bound}, counter);
                        } else {
                            json(child.tableName(), column.fieldname(), scope, row -> new Object[] {row[1], definition.resourceName(), row[2], bound}, counter);
                        }
                    }
                }
            }
        }
        signingKeys(counter);
    }

    private interface Binding { Object[] of(Object[] row); }

    /** A Secret column, paged by id; only values not yet on the current key are read. Each change checks the value is unchanged. */
    private void column(BResourceDefinition definition, String tableName, String fieldname, String[] scope, Binding binding, Counter counter) {
        String table = dialect.tableName(tableName);
        String column = name(fieldname);
        String where = column + " LIKE ? AND " + column + " NOT LIKE ?" + (scope == null ? "" : " AND parenttype = ? AND parentfield = ?");
        Object last = null;
        while (true) {
            List<Object> args = new ArrayList<>(List.of(BaobabSecrets.PREFIX + "%", BaobabSecrets.PREFIX + counter.current + ":%"));
            if (scope != null) args.addAll(List.of(scope[0], scope[1]));
            if (last != null) args.add(last);
            List<Object[]> rows = jdbc.query("SELECT id, tenant_id, " + (scope == null ? "id" : "parent_id") + ", " + column + " FROM " + table
                            + " WHERE " + where + (last == null ? "" : " AND id > ?") + " ORDER BY id FETCH FIRST " + page() + " ROWS ONLY",
                    (row, index) -> new Object[] {row.getObject(1), row.getString(2), row.getObject(3), row.getString(4)}, args.toArray());
            for (Object[] row : rows) {
                Object[] bound = binding.of(new Object[] {row[0], row[1], row[2]});
                String sealed = counter.reseal((String) row[3], (String) bound[0], (String) bound[1], bound[2], (String) bound[3]);
                if (sealed != null) jdbc.update("UPDATE " + table + " SET " + column + " = ? WHERE id = ? AND " + column + " = ?", sealed, row[0], row[3]);
            }
            if (rows.size() < page()) return;
            last = rows.get(rows.size() - 1)[0];
            counter.check.run();
        }
    }

    /** A Secret kept in extra data: every row is read, page by page, since JSON cannot be filtered the same way everywhere. */
    private void json(String tableName, String fieldname, String[] scope, Binding binding, Counter counter) {
        String table = dialect.tableName(tableName);
        Object last = null;
        while (true) {
            List<Object> args = new ArrayList<>();
            if (scope != null) args.addAll(List.of(scope[0], scope[1]));
            if (last != null) args.add(last);
            String where = (scope == null ? "1 = 1" : "parenttype = ? AND parentfield = ?") + (last == null ? "" : " AND id > ?");
            List<Object[]> rows = jdbc.query("SELECT id, tenant_id, " + (scope == null ? "id" : "parent_id") + ", additional_data FROM " + table
                            + " WHERE " + where + " ORDER BY id FETCH FIRST " + page() + " ROWS ONLY",
                    (row, index) -> new Object[] {row.getObject(1), row.getString(2), row.getObject(3), BaobabJsonUtils.columnText(row.getObject(4))}, args.toArray());
            for (Object[] row : rows) {
                String text = (String) row[3];
                if (text == null || !text.contains(BaobabSecrets.PREFIX)) continue;
                Map<String, Object> data = BaobabJsonUtils.toMap(text);
                if (!(data.get(fieldname) instanceof String value)) continue;
                Object[] bound = binding.of(new Object[] {row[0], row[1], row[2]});
                String sealed = counter.reseal(value, (String) bound[0], (String) bound[1], bound[2], (String) bound[3]);
                if (sealed == null) continue;
                data.put(fieldname, sealed);
                jdbc.update("UPDATE " + table + " SET additional_data = " + dialect.jsonParameter() + " WHERE id = ?", BaobabJsonUtils.toJson(data), row[0]);
            }
            if (rows.size() < page()) return;
            last = rows.get(rows.size() - 1)[0];
            counter.check.run();
        }
    }

    /** Sign in with Baobab's signing keys, sealed as the system's. */
    private void signingKeys(Counter counter) {
        List<Map<String, Object>> rows;
        try {
            rows = jdbc.queryForList("SELECT id, sealed_key FROM baobab_signing_keys");
        } catch (DataAccessException notThere) {
            return;
        }
        for (Map<String, Object> row : rows) {
            String id = String.valueOf(row.get("id"));
            String value = String.valueOf(row.get("sealed_key"));
            String sealed = counter.reseal(value, "system", "SigningKey", id, "key");
            if (sealed != null) jdbc.update("UPDATE baobab_signing_keys SET sealed_key = ? WHERE id = ? AND sealed_key = ?", sealed, id, value);
        }
    }

    private String name(String fieldname) {
        if (!fieldname.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new BaobabConfigurationException("Invalid column " + fieldname);
        return dialect == BaobabSqlDialect.POSTGRESQL ? "\"" + fieldname.toLowerCase(Locale.ROOT) + "\"" : fieldname;
    }
}
