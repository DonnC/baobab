package com.baobab.core.automation;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.baobab.core.automation.AutomationRun.Assignment;
import static com.baobab.core.automation.AutomationRun.Delivery;
import static com.baobab.core.automation.AutomationRun.Evidence;
import static com.baobab.core.automation.AutomationRun.State;

/**
 * The automation engine's own tables. Application code changes runs only through the engine's commands,
 * never through generic document CRUD.
 *
 * <p>A run is one row with a column for everything the dispatcher and workers search on, plus child tables
 * for what grows: attempts, history, receipts, events, deliveries and evidence. A change locks the run row,
 * applies the engine's operation to a detached snapshot and writes back only what changed.
 */
public final class JdbcAutomationStore {
    private static final String TERMINAL = "('COMPLETED','FAILED','STOPPED')";
    private static final int VIEW_HISTORY = 200;
    private static final int MAX_JSON_BYTES = 1_048_576;
    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {};
    private static final TypeReference<Map<String, Map<String, Object>>> OUTPUTS = new TypeReference<>() {};

    /** A run the dispatcher should look at now. */
    public record Due(String tenant, String id, String actor) {}

    /** Receipts, events and late results written during the current change, so it counts as a change. */
    private static final ScopedValue<boolean[]> CHILD_WRITES = ScopedValue.newInstance();

    private final JdbcTemplate jdbc;
    private final String runs;
    private final String bots;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    /** Published definitions never change, so each is read from the database once. */
    private final Map<String, AutomationDefinition> definitions = new ConcurrentHashMap<>();

    public JdbcAutomationStore(JdbcTemplate jdbc, ObjectMapper mapper) {
        AutomationTables tables = AutomationTables.of(jdbc);
        this.runs = tables.runs();
        this.bots = tables.bots();
        this.jdbc = jdbc;
        this.mapper = mapper;
        var dataSource = Objects.requireNonNull(jdbc.getDataSource());
        this.transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        AutomationSchema.apply(dataSource);
    }

    JdbcTemplate jdbc() { return jdbc; }

    /** The runs table, written for the connected database. */
    public String runsTable() { return runs; }

    /** Runs {@code command} in one transaction, or in the caller's when there is one. */
    public <T> T atomic(Supplier<T> command) { return transaction.execute(status -> command.get()); }

    // ---------------------------------------------------------------- runs

    /** Inserts a new run, or returns the existing run for the same business key when it is equivalent. */
    public AutomationRun insert(String instanceKey, AutomationRun run) {
        run.instanceKey = instanceKey;
        // Look first: on PostgreSQL a failed insert would abort a caller's surrounding transaction.
        var existing = jdbc.query("SELECT * FROM " + runs + " WHERE tenant=? AND workflow=? AND instance_key=?",
                this::mapRow, run.tenant, run.definition.name(), instanceKey).stream().findFirst();
        if (existing.isPresent()) return equivalent(existing.get(), run);
        try {
            transaction.executeWithoutResult(status -> {
                insertRow(run);
                writeChildren(run, 0, Map.of(), 0);
            });
            return run;
        } catch (DuplicateKeyException race) {
            // Another server accepted the same key at the same moment.
            return equivalent(jdbc.query("SELECT * FROM " + runs + " WHERE tenant=? AND workflow=? AND instance_key=?",
                    this::mapRow, run.tenant, run.definition.name(), instanceKey).stream().findFirst().orElseThrow(), run);
        }
    }

    private AutomationRun equivalent(AutomationRun existing, AutomationRun requested) {
        if (!existing.submissionDigest.equals(requested.submissionDigest)
                && (!existing.definition.equals(requested.definition) || !existing.input.equals(requested.input)))
            throw new IllegalStateException("Conflicting business instance submission");
        loadChildren(existing, true);
        return existing;
    }

    /** The run a worker's assignment belongs to, in this workspace: workers address their updates by assignment. */
    public Optional<String> runOfAssignment(String tenant, String assignment) {
        return jdbc.query("SELECT a.run_id FROM baobab_automation_attempt a JOIN " + runs + " r ON r.id = a.run_id WHERE a.id = ? AND r.tenant = ?",
                (row, index) -> row.getString(1), assignment, tenant).stream().findFirst();
    }

    /** A run with its history, consumed events and late results, for display and status. */
    public AutomationRun get(String tenant, String id) {
        AutomationRun run = load(tenant, id, false);
        loadChildren(run, true);
        return run;
    }

    public List<AutomationRun> list(String tenant, int limit, int offset) {
        return list(tenant, limit, offset, null, null);
    }

    /** Newest first, without child records. */
    public List<AutomationRun> list(String tenant, int limit, int offset, String state, String workflow) {
        if (limit < 1 || limit > 200 || offset < 0) throw new IllegalArgumentException("Invalid page");
        var args = new ArrayList<Object>();
        args.add(tenant);
        var sql = new StringBuilder("SELECT * FROM " + runs + " WHERE tenant=?");
        if (state != null && !state.isBlank()) {
            State.valueOf(state); // Only a known state reaches the query.
            sql.append(" AND state=?");
            args.add(state);
        }
        if (workflow != null && !workflow.isBlank()) {
            sql.append(" AND workflow=?");
            args.add(workflow);
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), this::mapRow, args.toArray());
    }

    /** Columns a listing may filter on with equality; anything else is refused rather than ignored. */
    public static final Set<String> FILTERABLE = Set.of("workflow", "version", "state", "control", "node", "actor", "instance_key",
            "parent_run", "root_run", "reference_type", "reference_id");

    /** Newest first, filtered by equality on {@link #FILTERABLE} columns. */
    public List<AutomationRun> find(String tenant, Map<String, String> filters, int limit, int offset) {
        if (limit < 1 || limit > 1000 || offset < 0) throw new IllegalArgumentException("Invalid page");
        var sql = new StringBuilder("SELECT * FROM " + runs + " WHERE tenant=?");
        var args = new ArrayList<Object>();
        args.add(tenant);
        for (var filter : filters.entrySet()) {
            if (!FILTERABLE.contains(filter.getKey())) throw new IllegalArgumentException("Cannot filter automation runs by " + filter.getKey());
            if (filter.getKey().equals("state")) State.valueOf(filter.getValue());
            sql.append(" AND ").append(filter.getKey()).append("=?");
            args.add(filter.getValue());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), this::mapRow, args.toArray());
    }

    /** A run without child records, or empty; for document views that must not fail on an unknown id. */
    public Optional<AutomationRun> find(String tenant, String id) {
        return jdbc.query("SELECT * FROM " + runs + " WHERE tenant=? AND id=?", this::mapRow, tenant, id).stream().findFirst();
    }

    /** Undelivered intents per run, for listings. */
    public Map<String, Long> pendingDeliveries(Collection<String> runIds) {
        if (runIds.isEmpty()) return Map.of();
        var counts = new HashMap<String, Long>();
        jdbc.query("SELECT run_id, COUNT(*) FROM baobab_automation_delivery WHERE state<>'DELIVERED' AND run_id IN ("
                + placeholders(runIds.size()) + ") GROUP BY run_id",
                rs -> { counts.put(rs.getString(1), rs.getLong(2)); }, runIds.toArray());
        return counts;
    }

    public boolean active(String tenant, String workflow) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + runs + " WHERE tenant=? AND workflow=? AND state NOT IN " + TERMINAL,
                Long.class, tenant, workflow) > 0;
    }

    /**
     * Runs needing the dispatcher now: native work that is ready, expired leases, native sessions to release,
     * timers and deadlines that have passed, and deliveries due. Paused and waiting runs cost nothing until then.
     */
    public List<Due> due(Set<String> nativeImplementations, Set<String> destinations, int limit) {
        var now = timestamp(Instant.now());
        var clauses = new ArrayList<String>();
        var args = new ArrayList<Object>();
        if (!nativeImplementations.isEmpty()) {
            clauses.add("(state='READY' AND control='RUN' AND implementation IN (" + placeholders(nativeImplementations.size())
                    + ") AND (retry_at IS NULL OR retry_at<=?))");
            args.addAll(nativeImplementations);
            args.add(now);
            clauses.add("(state='QUIESCING' AND owner_worker='native')");
        }
        clauses.add("(lease_until<=? AND state IN ('READY','RUNNING','QUIESCING','WAITING','PAUSED'))");
        args.add(now);
        clauses.add("(state IN ('WAITING','PAUSED') AND (wake_at<=? OR deadline_at<=?))");
        args.add(now);
        args.add(now);
        // An event the wait is for arrived without waking it, such as a child run finishing in its own transaction.
        clauses.add("(state='WAITING' AND wait_key IS NOT NULL AND EXISTS (SELECT 1 FROM baobab_automation_event e "
                + "WHERE e.run_id=r.id AND e.event_key=r.wait_key AND e.consumed_at IS NULL))");
        if (!destinations.isEmpty()) {
            clauses.add("id IN (SELECT run_id FROM baobab_automation_delivery WHERE destination IN (" + placeholders(destinations.size())
                    + ") AND ((state='PENDING' AND (retry_at IS NULL OR retry_at<=?)) OR (state='SENDING' AND lease_until<=?)))");
            args.addAll(destinations);
            args.add(now);
            args.add(now);
        }
        args.add(limit);
        return jdbc.query("SELECT tenant, id, actor FROM " + runs + " r WHERE " + String.join(" OR ", clauses)
                + " ORDER BY updated_at, id LIMIT ?", (rs, row) -> new Due(rs.getString(1), rs.getString(2), rs.getString(3)), args.toArray());
    }

    /** Ready runs a worker for this implementation can claim, oldest first. Other bots' backlogs never get in the way. */
    public List<String> claimable(String tenant, String implementation, int limit) {
        return jdbc.queryForList("SELECT id FROM " + runs + " WHERE tenant=? AND state='READY' AND control='RUN' AND implementation=? "
                + "AND (retry_at IS NULL OR retry_at<=?) ORDER BY updated_at, id LIMIT ?",
                String.class, tenant, implementation, timestamp(Instant.now()), limit);
    }

    /**
     * Applies {@code operation} to the locked run and saves what changed. A change that alters nothing keeps the
     * revision, so expected-revision guards hold across idle dispatcher passes.
     */
    public AutomationRun mutate(String tenant, String id, Consumer<AutomationRun> operation) {
        return transaction.execute(status -> {
            AutomationRun run = load(tenant, id, true);
            loadChildren(run, false);
            List<Object> before = rowValues(run);
            int attempts = run.attempts.size(), evidence = run.evidence.size();
            var deliveries = new LinkedHashMap<String, Delivery>();
            run.deliveries.forEach(d -> deliveries.put(d.id(), d));
            boolean[] childWrites = {false};
            ScopedValue.where(CHILD_WRITES, childWrites).run(() -> operation.accept(run));
            boolean changed = !rowValues(run).equals(before) || childWrites[0] || !run.history.isEmpty()
                    || run.attempts.size() != attempts || run.evidence.size() != evidence
                    || !run.deliveries.equals(new ArrayList<>(deliveries.values()));
            if (!changed) return run;
            run.revision++;
            run.updatedAt = Instant.now().toString();
            updateRow(run);
            writeChildren(run, attempts, deliveries, evidence);
            run.history = new ArrayList<>();
            return run;
        });
    }

    // ------------------------------------------------- records written during a change

    /** The signature stored for a message, if it was received before. */
    public Optional<String> receipt(String runId, String kind, String messageId) {
        return jdbc.queryForList("SELECT signature FROM baobab_automation_receipt WHERE run_id=? AND kind=? AND message_id=?",
                String.class, runId, kind, messageId).stream().findFirst();
    }

    public void saveReceipt(String runId, String kind, String messageId, String signature) {
        jdbc.update("INSERT INTO baobab_automation_receipt(run_id,kind,message_id,signature) VALUES(?,?,?,?)", runId, kind, messageId, signature);
        childWrite();
    }

    public record StoredEvent(String key, String expiresAt) {}

    public Optional<StoredEvent> event(String runId, String eventId) {
        return jdbc.query("SELECT event_key, expires_at FROM baobab_automation_event WHERE run_id=? AND event_id=?",
                (rs, row) -> new StoredEvent(rs.getString(1), text(rs, 2)), runId, eventId).stream().findFirst();
    }

    public void saveEvent(String runId, String eventId, String key, String expiresAt) {
        jdbc.update("INSERT INTO baobab_automation_event(run_id,event_id,event_key,expires_at,created_at) VALUES(?,?,?,?,?)",
                runId, eventId, key, timestamp(expiresAt), timestamp(Instant.now()));
        childWrite();
    }

    /** Consumes the oldest unexpired event with this key; one event wakes one wait. */
    public boolean consumeEvent(String runId, String key, Instant now) {
        var eventId = jdbc.queryForList("SELECT event_id FROM baobab_automation_event WHERE run_id=? AND event_key=? AND consumed_at IS NULL "
                + "AND (expires_at IS NULL OR expires_at>?) ORDER BY created_at, event_id LIMIT 1", String.class, runId, key, timestamp(now));
        if (eventId.isEmpty()) return false;
        jdbc.update("UPDATE baobab_automation_event SET consumed_at=? WHERE run_id=? AND event_id=?", timestamp(now), runId, eventId.get(0));
        childWrite();
        return true;
    }

    public int lateCount(String runId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM baobab_automation_late WHERE run_id=?", Integer.class, runId);
    }

    /** Keeps a message from a stale assignment as evidence; it never changes the run. */
    public void saveLate(String runId, String messageId, String digest, StepResult result) {
        try {
            jdbc.update("INSERT INTO baobab_automation_late(run_id,message_id,digest,result,created_at) VALUES(?,?,?,?,?)",
                    runId, messageId, digest, result == null ? null : json(result), timestamp(Instant.now()));
            childWrite();
        } catch (DuplicateKeyException repeated) {
            // The first copy is kept.
        }
    }

    // ---------------------------------------------------------------- inbox

    /** A request to start a run, accepted durably and turned into a run by the dispatcher. */
    public record InboxEntry(String id, String tenant, String actor, String source, String workflow, String version, String instanceKey,
                             Map<String, Object> input, String referenceType, String referenceId, String parentRun, int attempts) {}

    /**
     * Accepts a start request in the caller's transaction. The same business key for the same bot is accepted
     * once; the existing entry's id is returned for a repeat, so a redelivered message is harmless.
     */
    public String enqueue(String tenant, String actor, String source, String workflow, String version, String instanceKey,
                          Map<String, Object> input, RunOrigin origin) {
        if (instanceKey == null || instanceKey.isBlank() || instanceKey.length() > 200) throw new IllegalArgumentException("Invalid instance key");
        var existing = jdbc.queryForList("SELECT id FROM baobab_automation_inbox WHERE tenant=? AND workflow=? AND instance_key=?",
                String.class, tenant, workflow, instanceKey);
        if (!existing.isEmpty()) return existing.get(0);
        String id = UUID.randomUUID().toString();
        var now = timestamp(Instant.now());
        origin = origin == null ? RunOrigin.NONE : origin;
        jdbc.update("INSERT INTO baobab_automation_inbox(id,tenant,actor,source,workflow,version,instance_key,input,reference_type,reference_id,"
                + "parent_run,next_try_at,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)", id, tenant, actor, truncate(source, 200), workflow, version,
                instanceKey, json(input == null ? Map.of() : input), origin.referenceType(), origin.referenceId(), origin.parentRun(), now, now);
        return id;
    }

    /** Entries not yet turned into runs and due for a try, oldest first. */
    public List<InboxEntry> inbox(int limit) {
        return jdbc.query("SELECT * FROM baobab_automation_inbox WHERE run_id IS NULL AND next_try_at<=? ORDER BY created_at, id LIMIT ?",
                (rs, row) -> new InboxEntry(rs.getString("id"), rs.getString("tenant"), rs.getString("actor"), rs.getString("source"),
                        rs.getString("workflow"), rs.getString("version"), rs.getString("instance_key"), read(rs.getString("input"), OBJECT),
                        rs.getString("reference_type"), rs.getString("reference_id"), rs.getString("parent_run"), rs.getInt("attempts")),
                timestamp(Instant.now()), limit);
    }

    public void inboxAccepted(String id, String runId) {
        jdbc.update("UPDATE baobab_automation_inbox SET run_id=?, error=NULL WHERE id=?", runId, id);
    }

    /** Records why an entry could not start yet; it is tried again later, with growing gaps. */
    public void inboxFailed(String id, int attempts, String error) {
        long seconds = Math.min(3600, 5L * (1L << Math.min(attempts, 10)));
        jdbc.update("UPDATE baobab_automation_inbox SET attempts=?, error=?, next_try_at=? WHERE id=?",
                attempts + 1, truncate(error, 1000), timestamp(Instant.now().plusSeconds(seconds)), id);
    }

    /** Claims one polling trigger for this pass when it is due; other servers skip it while the lease lasts. */
    public boolean claimPoll(String tenant, String triggerKey, long everySeconds) {
        return atomic(() -> {
            var now = Instant.now();
            var next = jdbc.query("SELECT next_at, lease_until FROM baobab_automation_poll WHERE tenant=? AND trigger_key=? FOR UPDATE",
                    (rs, row) -> new Instant[]{rs.getObject(1, OffsetDateTime.class).toInstant(),
                            rs.getObject(2, OffsetDateTime.class) == null ? null : rs.getObject(2, OffsetDateTime.class).toInstant()},
                    tenant, triggerKey);
            if (next.isEmpty()) {
                jdbc.update("INSERT INTO baobab_automation_poll(tenant,trigger_key,next_at) VALUES(?,?,?)", tenant, triggerKey,
                        timestamp(now.plusSeconds(everySeconds)));
                return true;
            }
            if (next.get(0)[0].isAfter(now) || next.get(0)[1] != null && next.get(0)[1].isAfter(now)) return false;
            jdbc.update("UPDATE baobab_automation_poll SET next_at=?, lease_until=? WHERE tenant=? AND trigger_key=?",
                    timestamp(now.plusSeconds(everySeconds)), timestamp(now.plusSeconds(Math.min(everySeconds, 60))), tenant, triggerKey);
            return true;
        });
    }

    /** Non-terminal runs started by {@code parentRun}, other than {@code except}. */
    public int openChildren(String tenant, String parentRun, String except) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + runs + " WHERE tenant=? AND parent_run=? AND id<>? AND state NOT IN " + TERMINAL,
                Integer.class, tenant, parentRun, except);
    }

    // ---------------------------------------------------------- definitions

    /** Records a published definition. The same name and version can never be published with other content. */
    public void pinDefinition(AutomationDefinition definition, String digest) {
        pin(definition.name(), definition.version(), digest, json(definition));
        definitions.putIfAbsent(definitionKey(definition.name(), definition.version()), definition);
    }

    /** Records the code digest of a native step implementation. */
    /**
     * Records the code digest of a native step. Changed code under the same version is accepted only while no
     * unfinished run uses that step, so code never changes under a run in progress; otherwise publish a new version.
     */
    public void pinImplementation(String implementationKey, String implementation, String digest) {
        var previous = jdbc.queryForList("SELECT digest FROM " + bots + " WHERE workflow=? AND version=?",
                String.class, implementationKey, implementation);
        if (previous.isEmpty() || previous.get(0).equals(digest)) {
            pin(implementationKey, implementation, digest, null);
            return;
        }
        long using = jdbc.query("SELECT DISTINCT workflow, version FROM " + runs + " WHERE state NOT IN " + TERMINAL,
                        (rs, row) -> definition(rs.getString(1), rs.getString(2))).stream()
                .filter(definition -> definition.nodes().values().stream().anyMatch(node -> node.implementation().equals(implementation)))
                .count();
        if (using > 0) {
            long runs = jdbc.queryForObject("SELECT COUNT(*) FROM " + this.runs + " r WHERE state NOT IN " + TERMINAL
                    + " AND EXISTS (SELECT 1 FROM " + bots + " d WHERE d.workflow=r.workflow AND d.version=r.version "
                    + "AND d.definition LIKE ?)", Long.class, "%\"" + implementation + "\"%");
            throw new IllegalStateException("The code of " + implementation + " changed while " + runs + " unfinished run(s) use it. "
                    + "Let them finish, stop them, or publish the app under a new version.");
        }
        jdbc.update("UPDATE " + bots + " SET digest=? WHERE workflow=? AND version=?", digest, implementationKey, implementation);
        LoggerFactory.getLogger(JdbcAutomationStore.class).info("Step {} changed with no unfinished runs; pinned to its new code", implementation);
    }

    private void pin(String workflow, String version, String digest, String definition) {
        var previous = jdbc.queryForList("SELECT digest FROM " + bots + " WHERE workflow=? AND version=?",
                String.class, workflow, version);
        if (!previous.isEmpty()) {
            if (!digest.equals(previous.get(0))) throw new IllegalStateException("Published workflow version changed; publish a new version");
            return;
        }
        try {
            jdbc.update("INSERT INTO " + bots + "(workflow,version,digest,definition) VALUES(?,?,?,?)", workflow, version, digest, definition);
        } catch (DuplicateKeyException duplicate) {
            String raced = jdbc.queryForObject("SELECT digest FROM " + bots + " WHERE workflow=? AND version=?",
                    String.class, workflow, version);
            if (!digest.equals(raced)) throw new IllegalStateException("Published workflow version changed; publish a new version");
        }
    }

    private AutomationDefinition definition(String workflow, String version) {
        return definitions.computeIfAbsent(definitionKey(workflow, version), key -> {
            String stored = jdbc.queryForObject("SELECT definition FROM " + bots + " WHERE workflow=? AND version=?",
                    String.class, workflow, version);
            return read(stored, AutomationDefinition.class);
        });
    }

    public void requireRetainedNativeImplementations(Set<String> available) {
        var pinned = new HashSet<>(jdbc.queryForList(
                "SELECT version FROM " + bots + " WHERE workflow LIKE 'implementation.%'", String.class));
        var activeDefinitions = jdbc.query("SELECT DISTINCT workflow, version FROM " + runs + " WHERE state NOT IN " + TERMINAL,
                (rs, row) -> definition(rs.getString(1), rs.getString(2)));
        for (var definition : activeDefinitions)
            for (var node : definition.nodes().values())
                if (pinned.contains(node.implementation()) && !available.contains(node.implementation()))
                    throw new IllegalStateException("Active automation requires a retained native implementation: " + node.implementation());
    }

    // ------------------------------------------------------------- resources

    /** Administrator or app registration of a canonical installation-wide key; never released on a timeout. */
    public void registerResource(String key) {
        if (key == null || key.isBlank() || key.length() > 200) throw new IllegalArgumentException("Invalid resource key");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM baobab_automation_resource WHERE resource_key=?", Integer.class, key) > 0) return;
        try {
            jdbc.update("INSERT INTO baobab_automation_resource(resource_key,quarantined) VALUES(?,FALSE)", key);
        } catch (DuplicateKeyException existing) {
            // Keep the current owner or quarantine.
        }
    }

    public void reserve(String key, String run, String worker, String incarnation) {
        if (jdbc.update("UPDATE baobab_automation_resource SET owner_run=?,worker=?,incarnation=? WHERE resource_key=? "
                + "AND quarantined=FALSE AND (owner_run IS NULL OR (owner_run=? AND worker=? AND incarnation=?))",
                run, worker, incarnation, key, run, worker, incarnation) != 1)
            throw new IllegalStateException("Resource unavailable or quarantined: " + key);
    }

    public void release(String key, String run) {
        if (jdbc.update("UPDATE baobab_automation_resource SET owner_run=NULL,worker=NULL,incarnation=NULL "
                + "WHERE resource_key=? AND owner_run=? AND quarantined=FALSE", key, run) != 1)
            throw new IllegalStateException("Resource release requires reconciliation");
    }

    public void quarantine(String key, String run) {
        jdbc.update("UPDATE baobab_automation_resource SET quarantined=TRUE WHERE resource_key=? AND owner_run=?", key, run);
    }

    public void confirmCleanup(String key, String run) {
        if (jdbc.update("UPDATE baobab_automation_resource SET owner_run=NULL,worker=NULL,incarnation=NULL,quarantined=FALSE "
                + "WHERE resource_key=? AND owner_run=?", key, run) != 1)
            throw new IllegalStateException("Resource ownership changed");
    }

    // ------------------------------------------------------------ mapping

    private AutomationRun load(String tenant, String id, boolean lock) {
        return jdbc.query("SELECT * FROM " + runs + " WHERE tenant=? AND id=?" + (lock ? " FOR UPDATE" : ""), this::mapRow, tenant, id)
                .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Automation run not found"));
    }

    private AutomationRun mapRow(ResultSet rs, int row) throws SQLException {
        var run = new AutomationRun();
        run.id = rs.getString("id");
        run.tenant = rs.getString("tenant");
        run.definition = definition(rs.getString("workflow"), rs.getString("version"));
        run.instanceKey = rs.getString("instance_key");
        run.submissionDigest = rs.getString("submission_digest");
        run.actor = rs.getString("actor");
        run.parentRun = rs.getString("parent_run");
        run.rootRun = rs.getString("root_run");
        run.referenceType = rs.getString("reference_type");
        run.referenceId = rs.getString("reference_id");
        run.state = State.valueOf(rs.getString("state"));
        run.resumeState = rs.getString("resume_state") == null ? null : State.valueOf(rs.getString("resume_state"));
        run.control = AutomationRun.Control.valueOf(rs.getString("control"));
        run.node = rs.getString("node");
        run.visitId = rs.getString("visit_id");
        run.operationKey = rs.getString("operation_key");
        run.visitRetries = rs.getInt("visit_retries");
        run.checkpointSequence = rs.getLong("checkpoint_sequence");
        run.revision = rs.getLong("revision");
        run.reason = rs.getString("reason");
        run.waitKey = rs.getString("wait_key");
        run.wakeAt = text(rs, "wake_at");
        run.retryAt = text(rs, "retry_at");
        run.deadlineAt = text(rs, "deadline_at");
        run.resource = rs.getString("resource_key");
        run.resourceProvider = rs.getString("resource_provider");
        run.active = readNullable(rs.getString("active_assignment"), Assignment.class);
        run.resourceOwner = readNullable(rs.getString("resource_owner"), Assignment.class);
        run.pendingResult = readNullable(rs.getString("pending_result"), StepResult.class);
        run.rejectedResult = readNullable(rs.getString("rejected_result"), StepResult.class);
        run.input = read(rs.getString("input"), OBJECT);
        run.data = read(rs.getString("data"), OBJECT);
        run.checkpoint = read(rs.getString("checkpoint"), OBJECT);
        run.outputs = read(rs.getString("outputs"), OUTPUTS);
        run.createdAt = text(rs, "created_at");
        run.updatedAt = text(rs, "updated_at");
        return run;
    }

    private void loadChildren(AutomationRun run, boolean forView) {
        run.attempts = new ArrayList<>(jdbc.query("SELECT * FROM baobab_automation_attempt WHERE run_id=? ORDER BY seq",
                (rs, row) -> new Assignment(rs.getString("id"), rs.getString("worker"), rs.getString("incarnation"),
                        rs.getString("implementation"), rs.getString("operation_key"), text(rs, "expires_at")), run.id));
        run.deliveries = new ArrayList<>(jdbc.query("SELECT * FROM baobab_automation_delivery WHERE run_id=? ORDER BY seq",
                (rs, row) -> new Delivery(rs.getString("id"), rs.getString("destination"), read(rs.getString("payload"), OBJECT),
                        rs.getString("state"), rs.getInt("attempts"), text(rs, "retry_at"), rs.getString("owner"), text(rs, "lease_until")), run.id));
        run.evidence = new ArrayList<>(jdbc.query("SELECT * FROM baobab_automation_evidence WHERE run_id=? ORDER BY seq",
                (rs, row) -> new Evidence(rs.getString("message_id"), rs.getString("digest"), rs.getString("kind"), rs.getString("title"),
                        rs.getString("reference"), rs.getString("node"), text(rs, "at"), rs.getString("worker")), run.id));
        if (!forView) return;
        var history = jdbc.query("SELECT type, detail, actor, at FROM baobab_automation_journal WHERE run_id=? ORDER BY seq DESC LIMIT ?",
                (rs, row) -> Map.<String, Object>of("type", rs.getString(1), "detail", rs.getString(2), "actor", rs.getString(3), "at", text(rs, 4)),
                run.id, VIEW_HISTORY);
        Collections.reverse(history);
        run.history = new ArrayList<>(history);
        run.consumedEvents = new LinkedHashSet<>(jdbc.queryForList(
                "SELECT event_id FROM baobab_automation_event WHERE run_id=? AND consumed_at IS NOT NULL ORDER BY consumed_at, event_id", String.class, run.id));
        run.lateResults = new LinkedHashMap<>();
        jdbc.query("SELECT message_id, result FROM baobab_automation_late WHERE run_id=? AND result IS NOT NULL ORDER BY created_at, message_id",
                rs -> { run.lateResults.put(rs.getString(1), read(rs.getString(2), StepResult.class)); }, run.id);
    }

    private static final String COLUMNS = "tenant,workflow,version,instance_key,submission_digest,actor,parent_run,root_run,"
            + "reference_type,reference_id,state,resume_state,control,node,implementation,visit_id,operation_key,visit_retries,"
            + "checkpoint_sequence,reason,wait_key,wake_at,retry_at,deadline_at,lease_until,resource_key,resource_provider,owner_worker,"
            + "active_assignment,resource_owner,pending_result,rejected_result,input,data,checkpoint,outputs";

    /** Every stored column except identity, revision and timestamps, in {@link #COLUMNS} order. */
    private List<Object> rowValues(AutomationRun run) {
        boolean terminal = run.state == State.COMPLETED || run.state == State.FAILED || run.state == State.STOPPED;
        var node = run.definition.nodes().get(run.node);
        var owner = run.resourceOwner != null ? run.resourceOwner : run.active;
        return Arrays.asList(run.tenant, run.definition.name(), run.definition.version(), run.instanceKey, run.submissionDigest, run.actor,
                run.parentRun, run.rootRun, run.referenceType, run.referenceId, run.state.name(),
                run.resumeState == null ? null : run.resumeState.name(), run.control.name(), run.node,
                terminal || node == null ? null : node.implementation(), run.visitId, run.operationKey, run.visitRetries,
                run.checkpointSequence, truncate(run.reason, 1000), run.waitKey, timestamp(run.wakeAt), timestamp(run.retryAt),
                timestamp(run.deadlineAt), timestamp(leaseUntil(run)), run.resource, run.resourceProvider, owner == null ? null : owner.worker(),
                jsonNullable(run.active), jsonNullable(run.resourceOwner), jsonNullable(run.pendingResult), jsonNullable(run.rejectedResult),
                json(run.input), json(run.data), json(run.checkpoint), json(run.outputs));
    }

    private void insertRow(AutomationRun run) {
        var values = new ArrayList<>(rowValues(run));
        values.add(0, run.id);
        values.add(run.revision);
        values.add(timestamp(run.createdAt));
        values.add(timestamp(run.updatedAt));
        jdbc.update("INSERT INTO " + runs + "(id," + COLUMNS + ",revision,created_at,updated_at) VALUES("
                + placeholders(values.size()) + ")", values.toArray());
    }

    private void updateRow(AutomationRun run) {
        var assignments = String.join("=?,", COLUMNS.split(",")) + "=?,revision=?,updated_at=?";
        var values = new ArrayList<>(rowValues(run));
        values.add(run.revision);
        values.add(timestamp(run.updatedAt));
        values.add(run.id);
        values.add(run.tenant);
        jdbc.update("UPDATE " + runs + " SET " + assignments + " WHERE id=? AND tenant=?", values.toArray());
    }

    /** Appends new attempts, evidence and history, and saves new or changed deliveries. */
    private void writeChildren(AutomationRun run, int knownAttempts, Map<String, Delivery> knownDeliveries, int knownEvidence) {
        for (int i = knownAttempts; i < run.attempts.size(); i++) {
            var a = run.attempts.get(i);
            jdbc.update("INSERT INTO baobab_automation_attempt(id,run_id,seq,worker,incarnation,implementation,operation_key,expires_at) VALUES(?,?,?,?,?,?,?,?)",
                    a.id(), run.id, i, a.worker(), a.incarnation(), a.implementation(), a.operationKey(), timestamp(a.expiresAt()));
        }
        for (int i = knownEvidence; i < run.evidence.size(); i++) {
            var e = run.evidence.get(i);
            jdbc.update("INSERT INTO baobab_automation_evidence(run_id,message_id,seq,digest,kind,title,reference,node,worker,at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    run.id, e.messageId(), i, e.digest(), e.kind(), e.title(), e.reference(), e.node(), e.worker(), timestamp(e.at()));
        }
        for (int i = 0; i < run.deliveries.size(); i++) {
            var d = run.deliveries.get(i);
            var known = knownDeliveries.get(d.id());
            if (d.equals(known)) continue;
            if (known == null)
                jdbc.update("INSERT INTO baobab_automation_delivery(id,run_id,tenant,seq,destination,payload,state,attempts,retry_at,owner,lease_until) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?)", d.id(), run.id, run.tenant, i, d.destination(), json(d.payload()), d.state(),
                        d.attempts(), timestamp(d.retryAt()), d.owner(), timestamp(d.leaseUntil()));
            else
                jdbc.update("UPDATE baobab_automation_delivery SET state=?,attempts=?,retry_at=?,owner=?,lease_until=? WHERE id=? AND run_id=?",
                        d.state(), d.attempts(), timestamp(d.retryAt()), d.owner(), timestamp(d.leaseUntil()), d.id(), run.id);
        }
        if (!run.history.isEmpty()) {
            long next = jdbc.queryForObject("SELECT COALESCE(MAX(seq), 0) FROM baobab_automation_journal WHERE run_id=?", Long.class, run.id);
            for (var entry : run.history)
                jdbc.update("INSERT INTO baobab_automation_journal(run_id,seq,type,detail,actor,at) VALUES(?,?,?,?,?,?)", run.id, ++next,
                        String.valueOf(entry.get("type")), truncate(String.valueOf(entry.get("detail")), 1000),
                        String.valueOf(entry.get("actor")), timestamp(String.valueOf(entry.get("at"))));
        }
    }

    private static String leaseUntil(AutomationRun run) {
        String active = run.active == null ? null : run.active.expiresAt();
        String owner = run.resourceOwner == null ? null : run.resourceOwner.expiresAt();
        if (active == null) return owner;
        if (owner == null) return active;
        return Instant.parse(active).isBefore(Instant.parse(owner)) ? active : owner;
    }

    private static void childWrite() {
        if (CHILD_WRITES.isBound()) CHILD_WRITES.get()[0] = true;
    }

    private static String definitionKey(String workflow, String version) { return workflow + '\u0000' + version; }

    private static String placeholders(int count) { return String.join(",", Collections.nCopies(count, "?")); }

    private static String truncate(String value, int length) {
        return value == null || value.length() <= length ? value : value.substring(0, length);
    }

    private static OffsetDateTime timestamp(Instant value) { return value == null ? null : value.atOffset(ZoneOffset.UTC); }

    private static OffsetDateTime timestamp(String value) { return value == null ? null : timestamp(Instant.parse(value)); }

    private static String text(ResultSet rs, String column) throws SQLException {
        var value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant().toString();
    }

    private static String text(ResultSet rs, int column) throws SQLException {
        var value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant().toString();
    }

    private String json(Object value) {
        try {
            String encoded = mapper.writeValueAsString(value);
            // Large files and screenshots belong in Files, referenced from the run.
            if (encoded.length() > MAX_JSON_BYTES / 4 && encoded.getBytes(StandardCharsets.UTF_8).length > MAX_JSON_BYTES)
                throw new IllegalStateException("Automation value exceeds 1 MiB; use artifact references");
            return encoded;
        } catch (JacksonException failure) {
            throw new IllegalStateException("Cannot encode automation state", failure);
        }
    }

    private String jsonNullable(Object value) { return value == null ? null : json(value); }

    private <T> T read(String value, Class<T> type) {
        try {
            return mapper.readValue(value, type);
        } catch (JacksonException failure) {
            throw new IllegalStateException("Cannot decode automation state", failure);
        }
    }

    private <T> T read(String value, TypeReference<T> type) {
        try {
            return mapper.readValue(value, type);
        } catch (JacksonException failure) {
            throw new IllegalStateException("Cannot decode automation state", failure);
        }
    }

    private <T> T readNullable(String value, Class<T> type) { return value == null ? null : read(value, type); }
}
