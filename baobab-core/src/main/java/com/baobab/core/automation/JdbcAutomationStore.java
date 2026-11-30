package com.baobab.core.automation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.function.Consumer;

/** Isolated engine repository; application code cannot mutate it through generic document CRUD. */
public final class JdbcAutomationStore {
    private static final java.time.format.DateTimeFormatter ORDER_TIME = new java.time.format.DateTimeFormatterBuilder().appendInstant(9).toFormatter();
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    JdbcTemplate jdbc() { return jdbc; }
    <T> T atomic(java.util.function.Supplier<T> command) { return transaction.execute(status -> command.get()); }
    boolean active(String tenant, String workflow) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM baobab_automation_run WHERE tenant=? AND workflow=? AND state NOT IN ('COMPLETED','FAILED','STOPPED')", Long.class, tenant, workflow) > 0;
    }

    public JdbcAutomationStore(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc; this.mapper = mapper;
        this.transaction = new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        // Initial additive engine schema, portable to H2 and PostgreSQL. Construct only when explicitly enabled.
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_automation_run (id VARCHAR(36) PRIMARY KEY, tenant VARCHAR(120) NOT NULL, "
            + "workflow VARCHAR(120) NOT NULL, instance_key VARCHAR(200) NOT NULL, payload TEXT NOT NULL, "
            + "UNIQUE(tenant, workflow, instance_key))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_automation_resource (resource_key VARCHAR(200) PRIMARY KEY, "
            + "owner_run VARCHAR(36), worker VARCHAR(200), incarnation VARCHAR(200), quarantined BOOLEAN NOT NULL)");
        jdbc.execute("ALTER TABLE baobab_automation_run ADD COLUMN IF NOT EXISTS state VARCHAR(24)");
        jdbc.execute("ALTER TABLE baobab_automation_run ADD COLUMN IF NOT EXISTS touched VARCHAR(40)");
        jdbc.execute("ALTER TABLE baobab_automation_run ADD COLUMN IF NOT EXISTS created_at VARCHAR(40)");
        jdbc.execute("ALTER TABLE baobab_automation_run ADD COLUMN IF NOT EXISTS delivery_pending BOOLEAN DEFAULT FALSE");
        jdbc.execute("CREATE INDEX IF NOT EXISTS baobab_automation_queue_idx ON baobab_automation_run(state,touched)");
        jdbc.query("SELECT payload FROM baobab_automation_run WHERE state IS NULL", (rs, row) -> decode(rs.getString(1)))
            .forEach(run -> jdbc.update("UPDATE baobab_automation_run SET state=?,touched=? WHERE id=?", run.state.name(), "", run.id));
        jdbc.query("SELECT payload FROM baobab_automation_run WHERE created_at IS NULL OR LENGTH(created_at)<>30", (rs, row) -> decode(rs.getString(1)))
            .forEach(run -> jdbc.update("UPDATE baobab_automation_run SET created_at=? WHERE id=?", orderTime(run.createdAt), run.id));
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_automation_definition (workflow VARCHAR(120) NOT NULL, version VARCHAR(200) NOT NULL, digest VARCHAR(64) NOT NULL, PRIMARY KEY(workflow,version))");
    }

    public AutomationRun insert(String instanceKey, AutomationRun run) {
        try {
            jdbc.update("INSERT INTO baobab_automation_run(id,tenant,workflow,instance_key,payload,state,touched,created_at,delivery_pending) VALUES(?,?,?,?,?,?,?,?,FALSE)",
                run.id, run.tenant, run.definition.name(), instanceKey, encode(run), run.state.name(), orderTime(run.createdAt), orderTime(run.createdAt));
            return run;
        } catch (DuplicateKeyException duplicate) {
            AutomationRun existing = jdbc.query("SELECT payload FROM baobab_automation_run WHERE tenant=? AND workflow=? AND instance_key=?",
                (rs, row) -> decode(rs.getString(1)), run.tenant, run.definition.name(), instanceKey).stream().findFirst().orElseThrow();
            // Additive optional fields must not invalidate an equivalent pre-extension acceptance receipt.
            if (!existing.submissionDigest.equals(run.submissionDigest)
                && (!existing.definition.equals(run.definition) || !existing.input.equals(run.input)))
                throw new IllegalStateException("Conflicting business instance submission");
            return existing;
        }
    }

    public AutomationRun get(String tenant, String id) {
        return load(tenant, id, false);
    }

    public java.util.List<AutomationRun> list(String tenant, int limit, int offset) {
        return list(tenant, limit, offset, null, null);
    }
    public java.util.List<AutomationRun> list(String tenant, int limit, int offset, String state, String workflow) {
        if (limit < 1 || limit > 200 || offset < 0) throw new IllegalArgumentException("Invalid page");
        var args = new java.util.ArrayList<Object>(); args.add(tenant);
        String filter = "";
        if (state != null && !state.isBlank()) { AutomationRun.State.valueOf(state); filter += " AND state=?"; args.add(state); }
        if (workflow != null && !workflow.isBlank()) { filter += " AND workflow=?"; args.add(workflow); }
        args.add(limit); args.add(offset);
        return jdbc.query("SELECT payload,instance_key FROM baobab_automation_run WHERE tenant=?" + filter + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",
            (rs, row) -> { var run = decode(rs.getString(1)); run.instanceKey = rs.getString(2); return run; }, args.toArray());
    }

    /** Trusted dispatcher only. Tenant is restored independently for each detached run. */
    public java.util.List<AutomationRun> pending(int limit) {
        return jdbc.query("SELECT payload FROM baobab_automation_run WHERE state IN ('READY','RUNNING','QUIESCING','WAITING','PAUSED') OR delivery_pending=TRUE ORDER BY touched,id LIMIT ?",
            (rs, row) -> decode(rs.getString(1)), limit);
    }
    public java.util.List<AutomationRun> pending(String tenant, int limit) {
        return jdbc.query("SELECT payload FROM baobab_automation_run WHERE tenant=? AND state='READY' ORDER BY touched,id LIMIT ?",
            (rs, row) -> decode(rs.getString(1)), tenant, limit);
    }

    public void pinDefinition(String workflow, String version, String digest) {
        try { jdbc.update("INSERT INTO baobab_automation_definition(workflow,version,digest) VALUES(?,?,?)", workflow, version, digest); }
        catch (DuplicateKeyException duplicate) {
            String previous = jdbc.queryForObject("SELECT digest FROM baobab_automation_definition WHERE workflow=? AND version=?", String.class, workflow, version);
            if (!digest.equals(previous)) throw new IllegalStateException("Published workflow version changed; publish a new version");
        }
    }
    public void requireRetainedNativeImplementations(java.util.Set<String> available) {
        var pinned = new java.util.HashSet<>(jdbc.queryForList("SELECT version FROM baobab_automation_definition WHERE workflow LIKE 'implementation.%'", String.class));
        for (var run : jdbc.query("SELECT payload FROM baobab_automation_run WHERE state NOT IN ('COMPLETED','FAILED','STOPPED')", (rs, row) -> decode(rs.getString(1)))) {
            for (var node : run.definition.nodes().values())
                if (pinned.contains(node.implementation()) && !available.contains(node.implementation()))
                    throw new IllegalStateException("Active automation requires a retained native implementation: " + node.implementation());
        }
    }

    /** Administrator/app registration of canonical installation-wide keys; never auto-release on timeout. */
    public void registerResource(String key) {
        if (key == null || key.isBlank() || key.length() > 200) throw new IllegalArgumentException("Invalid resource key");
        try { jdbc.update("INSERT INTO baobab_automation_resource(resource_key,quarantined) VALUES(?,FALSE)", key); }
        catch (DuplicateKeyException existing) { /* Preserve an existing owner or quarantine. */ }
    }
    public void reserve(String key, String run, String worker, String incarnation) {
        if (jdbc.update("UPDATE baobab_automation_resource SET owner_run=?,worker=?,incarnation=? WHERE resource_key=? "
                + "AND quarantined=FALSE AND (owner_run IS NULL OR (owner_run=? AND worker=? AND incarnation=?))",
                run, worker, incarnation, key, run, worker, incarnation) != 1)
            throw new IllegalStateException("Resource unavailable or quarantined: " + key);
    }
    public void release(String key, String run) {
        if (jdbc.update("UPDATE baobab_automation_resource SET owner_run=NULL,worker=NULL,incarnation=NULL WHERE resource_key=? AND owner_run=? AND quarantined=FALSE", key, run) != 1)
            throw new IllegalStateException("Resource release requires reconciliation");
    }
    public void quarantine(String key, String run) {
        jdbc.update("UPDATE baobab_automation_resource SET quarantined=TRUE WHERE resource_key=? AND owner_run=?", key, run);
    }
    public void confirmCleanup(String key, String run) {
        if (jdbc.update("UPDATE baobab_automation_resource SET owner_run=NULL,worker=NULL,incarnation=NULL,quarantined=FALSE WHERE resource_key=? AND owner_run=?", key, run) != 1)
            throw new IllegalStateException("Resource ownership changed");
    }

    public AutomationRun mutate(String tenant, String id, Consumer<AutomationRun> operation) {
        return transaction.execute(status -> {
            AutomationRun run = load(tenant, id, true);
            operation.accept(run);
            run.revision++;
            run.updatedAt = java.time.Instant.now().toString();
            boolean deliveryPending = run.deliveries.stream().anyMatch(d -> !d.state().equals("DELIVERED") && !d.state().equals("FAILED"));
            jdbc.update("UPDATE baobab_automation_run SET payload=?,state=?,touched=?,delivery_pending=? WHERE id=? AND tenant=?",
                encode(run), run.state.name(), orderTime(run.updatedAt), deliveryPending, id, tenant);
            return run;
        });
    }

    private AutomationRun load(String tenant, String id, boolean locked) {
        return jdbc.query("SELECT payload FROM baobab_automation_run WHERE tenant=? AND id=?" + (locked ? " FOR UPDATE" : ""),
            (rs, row) -> decode(rs.getString(1)), tenant, id).stream().findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Automation run not found"));
    }

    private String encode(AutomationRun run) {
        try {
            String payload = mapper.writeValueAsString(run);
            if (payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 1_048_576)
                throw new IllegalStateException("Automation snapshot exceeds 1 MiB; use artifact references");
            return payload;
        } catch (java.io.IOException e) { throw new IllegalStateException("Cannot encode automation state", e); }
    }
    private static String orderTime(String value) { return value == null ? "" : ORDER_TIME.format(java.time.Instant.parse(value)); }
    private AutomationRun decode(String payload) {
        try { return mapper.readValue(payload, AutomationRun.class); }
        catch (java.io.IOException e) { throw new IllegalStateException("Cannot decode automation state", e); }
    }
}
