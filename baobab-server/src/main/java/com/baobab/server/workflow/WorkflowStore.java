package com.baobab.server.workflow;


import com.baobab.core.document.WorkflowAction;
import com.baobab.core.document.WorkflowInstance;
import com.baobab.core.document.WorkflowStep;
import com.baobab.core.document.WorkflowStepPool;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.WorkflowActionService;
import com.baobab.core.service.WorkflowInstanceService;
import com.baobab.core.service.WorkflowStepPoolService;
import com.baobab.core.service.WorkflowStepService;
import com.baobab.core.workflow.GateEvaluator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;

import static com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW_ACTION;
import static com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW_INSTANCE;
import static com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW_STEP;
import static com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW_STEP_POOL;

/** Reads and writes the workflow records. Only the workflow engine calls it; Desk and REST see them read-only. */
@Component
class WorkflowStore {
    private final WorkflowInstanceService instances;
    private final WorkflowStepService steps;
    private final WorkflowStepPoolService pools;
    private final WorkflowActionService actions;
    private final JdbcTemplate jdbc;
    private final BaobabDB db;
    private WorkflowChanges changes;

    WorkflowStore(WorkflowInstanceService instances, WorkflowStepService steps, WorkflowStepPoolService pools,
            WorkflowActionService actions, JdbcTemplate jdbc, BaobabDB db) {
        this.instances = instances;
        this.steps = steps;
        this.pools = pools;
        this.actions = actions;
        this.jdbc = jdbc;
        this.db = db;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void changes(WorkflowChanges changes) {
        this.changes = changes;
    }

    /** Counts a change to who may decide what, after the commit, so My approvals counts are fresh on every server. */
    private void touched() {
        if (changes != null) changes.touched();
    }

    Optional<WorkflowInstance> instance(String documentType, String recordId) {
        return instances.getList(WORKFLOW_INSTANCE, List.of(
                new FilterCriterion(WorkflowInstance.REFERENCE_TYPE, SqlFilterOperator.EQ, documentType),
                new FilterCriterion(WorkflowInstance.REFERENCE_ID, SqlFilterOperator.EQ, recordId)), 1, 0).stream().findFirst();
    }

    List<WorkflowInstance> instances(Collection<String> names) {
        return names.isEmpty() ? List.of() : instances.getList(WORKFLOW_INSTANCE,
                List.of(new FilterCriterion("name", SqlFilterOperator.IN, List.copyOf(names))), names.size(), 0);
    }

    /** Holds the instance's row until the transaction ends, so two people acting at once take turns. */
    void lock(WorkflowInstance instance) {
        jdbc.queryForList("SELECT id FROM " + db.table(WORKFLOW_INSTANCE) + " WHERE tenant_id = ? AND id = ? FOR UPDATE",
                TenantContext.requireTenantId(), instance.getId());
    }

    /** The instance as stored now, read after taking the lock. */
    WorkflowInstance reload(WorkflowInstance instance) {
        return instances.findById(instance.getId()).orElse(instance);
    }

    WorkflowInstance insert(WorkflowInstance instance) {
        instance.setResourceType(WORKFLOW_INSTANCE);
        touched();
        return instances.insert(WORKFLOW_INSTANCE, instance);
    }

    WorkflowInstance save(WorkflowInstance instance) {
        touched();
        return instances.save(instance);
    }

    Optional<WorkflowStep> step(String name) {
        return name == null ? Optional.empty() : steps.getDocument(WORKFLOW_STEP, name);
    }

    /** Document types with open steps in this workspace; one row per type. */
    List<String> typesWithOpenSteps() {
        return jdbc.queryForList("SELECT DISTINCT reference_type FROM " + db.table(WORKFLOW_STEP) + " WHERE tenant_id = ? AND status = ?",
                String.class, TenantContext.requireTenantId(), WorkflowStep.OPEN);
    }

    /** Open steps of these types, oldest first; held or past due only when asked. */
    List<WorkflowStep> openSteps(Collection<String> types, boolean held, boolean overdue, int limit, int offset) {
        List<FilterCriterion> filters = new ArrayList<>(List.of(
                new FilterCriterion("status", SqlFilterOperator.EQ, WorkflowStep.OPEN),
                new FilterCriterion("reference_type", SqlFilterOperator.IN, List.copyOf(types))));
        if (held) filters.add(new FilterCriterion("held_since", SqlFilterOperator.LT, Instant.now()));
        if (overdue) filters.add(new FilterCriterion("due_at", SqlFilterOperator.LT, Instant.now()));
        return steps.getList(WORKFLOW_STEP, filters, ListOrder.ascending("entered_at"), limit, offset);
    }

    List<WorkflowStep> steps(Collection<String> names) {
        return names.isEmpty() ? List.of() : steps.getList(WORKFLOW_STEP,
                List.of(new FilterCriterion("name", SqlFilterOperator.IN, List.copyOf(names))), names.size(), 0);
    }

    /** Steps of one instance, newest first. */
    List<WorkflowStep> steps(String instance, int limit, int offset) {
        return steps.getList(WORKFLOW_STEP, List.of(new FilterCriterion(WorkflowStep.INSTANCE, SqlFilterOperator.EQ, instance)),
                ListOrder.descending("entered_at"), limit, offset);
    }

    WorkflowStep insert(WorkflowStep step) {
        step.setResourceType(WORKFLOW_STEP);
        touched();
        return steps.insert(WORKFLOW_STEP, step);
    }

    WorkflowStep save(WorkflowStep step) {
        touched();
        return steps.save(step);
    }

    /** Removes a deleted draft's workflow: its approver lists, steps and the instance. Its decisions stay in the history. */
    void deleteDraft(WorkflowInstance instance) {
        touched();
        String tenant = TenantContext.requireTenantId();
        jdbc.update("DELETE FROM " + db.table(WORKFLOW_STEP_POOL) + " WHERE tenant_id = ? AND step IN (SELECT name FROM "
                + db.table(WORKFLOW_STEP) + " WHERE tenant_id = ? AND instance = ?)", tenant, tenant, instance.getName());
        jdbc.update("DELETE FROM " + db.table(WORKFLOW_STEP) + " WHERE tenant_id = ? AND instance = ?", tenant, instance.getName());
        jdbc.update("DELETE FROM " + db.table(WORKFLOW_INSTANCE) + " WHERE tenant_id = ? AND name = ?", tenant, instance.getName());
    }

    void insert(WorkflowStepPool pool) {
        pool.setResourceType(WORKFLOW_STEP_POOL);
        touched();
        pools.insert(WORKFLOW_STEP_POOL, pool);
    }

    /** Takes a step off My approvals once it closes. */
    void closePools(String step) {
        touched();
        jdbc.update("UPDATE " + db.table(WORKFLOW_STEP_POOL) + " SET status = ?, modified_at = ? WHERE tenant_id = ? AND step = ?",
                WorkflowStep.DONE, java.sql.Timestamp.from(Instant.now()), TenantContext.requireTenantId(), step);
    }

    /** Moves the due time of a step's pool rows, after a hold, so My approvals' overdue filter stays right. */
    void moveDue(String step, Instant due) {
        touched();
        jdbc.update("UPDATE " + db.table(WORKFLOW_STEP_POOL) + " SET due_at = ?, modified_at = ? WHERE tenant_id = ? AND step = ?",
                due == null ? null : java.sql.Timestamp.from(due), java.sql.Timestamp.from(Instant.now()), TenantContext.requireTenantId(), step);
    }

    /**
     * Claims a step's reminder or overdue handling for this server: sets the marker only if it is still unset, the step
     * open and not held, so two servers sweeping at once act once. {@code marker} is reminded_at or overdue_at.
     */
    boolean claim(Object stepId, String marker) {
        if (!"reminded_at".equals(marker) && !"overdue_at".equals(marker)) throw new IllegalArgumentException(marker);
        return jdbc.update("UPDATE " + db.table(WORKFLOW_STEP) + " SET " + marker + " = ? WHERE tenant_id = ? AND id = ? AND " + marker
                + " IS NULL AND status = ? AND held_since IS NULL", java.sql.Timestamp.from(Instant.now()), TenantContext.requireTenantId(),
                stepId, WorkflowStep.OPEN) == 1;
    }

    /** Gives a claim back, so the next run tries the step again. */
    void release(Object stepId, String marker) {
        if (!"reminded_at".equals(marker) && !"overdue_at".equals(marker)) throw new IllegalArgumentException(marker);
        jdbc.update("UPDATE " + db.table(WORKFLOW_STEP) + " SET " + marker + " = NULL WHERE tenant_id = ? AND id = ?",
                TenantContext.requireTenantId(), stepId);
    }

    /** Open, unheld steps whose reminder or due time has passed and which were not handled yet; a page, oldest first. */
    List<Map<String, Object>> dueSteps(String timeColumn, String marker, Instant now, int limit) {
        if (!Set.of("remind_at", "due_at").contains(timeColumn) || !Set.of("reminded_at", "overdue_at").contains(marker)) throw new IllegalArgumentException(timeColumn);
        return jdbc.queryForList("SELECT id, name FROM " + db.table(WORKFLOW_STEP) + " WHERE tenant_id = ? AND status = ? AND " + timeColumn
                + " <= ? AND " + marker + " IS NULL AND held_since IS NULL ORDER BY " + timeColumn + " LIMIT ?", TenantContext.requireTenantId(),
                WorkflowStep.OPEN, java.sql.Timestamp.from(now), limit);
    }

    /** Workspaces with steps whose reminder or due time has passed and which were not handled yet. */
    List<String> tenantsWithDueSteps(Instant now) {
        return jdbc.queryForList("SELECT DISTINCT tenant_id FROM " + db.table(WORKFLOW_STEP) + " WHERE status = ? AND held_since IS NULL AND"
                + " ((remind_at <= ? AND reminded_at IS NULL) OR (due_at <= ? AND overdue_at IS NULL))", String.class, WorkflowStep.OPEN,
                java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
    }

    /** Open pool rows for the given keys, oldest first; a page of candidates for My approvals. */
    List<WorkflowStepPool> openPools(Collection<String> keys, String documentType, boolean overdueOnly, int limit, int offset) {
        return openPools(keys, documentType, overdueOnly, null, limit, offset);
    }

    List<WorkflowStepPool> openPools(Collection<String> keys, String documentType, boolean overdueOnly, String state, int limit, int offset) {
        List<FilterCriterion> filters = new java.util.ArrayList<>(List.of(
                new FilterCriterion(WorkflowStepPool.STATUS, SqlFilterOperator.EQ, WorkflowStep.OPEN),
                new FilterCriterion(WorkflowStepPool.POOL_KEY, SqlFilterOperator.IN, List.copyOf(keys))));
        if (documentType != null && !documentType.isBlank()) filters.add(new FilterCriterion("reference_type", SqlFilterOperator.EQ, documentType));
        if (overdueOnly) filters.add(new FilterCriterion("due_at", SqlFilterOperator.LT, Instant.now()));
        if (state != null && !state.isBlank()) filters.add(new FilterCriterion("state", SqlFilterOperator.EQ, state));
        return pools.getList(WORKFLOW_STEP_POOL, filters, ListOrder.ascending(WorkflowStepPool.ENTERED_AT), limit, offset);
    }

    /**
     * Every decision on one step. A remembered group holds at most {@link WorkflowPeople#REMEMBERED} people and each
     * decides once, so this cap is above any step's real count; it guards against a runaway, not a normal step.
     */
    List<WorkflowAction> decisions(String step) {
        return actions.getList(WORKFLOW_ACTION, List.of(new FilterCriterion(WorkflowAction.STEP, SqlFilterOperator.EQ, step)),
                ListOrder.ascending("acted_at"), STEP_DECISIONS, 0);
    }

    /** Each approver line remembers at most REMEMBERED people, plus people a step is reassigned or escalated to. */
    static final int STEP_DECISIONS = WorkflowPeople.REMEMBERED * (GateEvaluator.MAX_LEAVES + 1);

    /** People who approved a level other than {@code state} in this revision of a record; one row per person. */
    Set<String> approversOfOtherLevels(String documentType, String recordId, int revision, String state) {
        return new java.util.LinkedHashSet<>(jdbc.queryForList("SELECT DISTINCT completed_by FROM " + db.table(WORKFLOW_ACTION)
                + " WHERE tenant_id = ? AND reference_type = ? AND reference_id = ? AND revision = ? AND decision = 'approve' AND current_state <> ?"
                + " AND completed_by IS NOT NULL", String.class, TenantContext.requireTenantId(), documentType, recordId, revision, state));
    }

    /** Every decision on these steps, read a page at a time so none is left out. */
    List<WorkflowAction> decisions(Collection<String> steps) {
        if (steps.isEmpty()) return List.of();
        List<FilterCriterion> filter = List.of(new FilterCriterion(WorkflowAction.STEP, SqlFilterOperator.IN, List.copyOf(steps)));
        List<WorkflowAction> all = new ArrayList<>();
        for (int offset = 0; ; offset += DECISION_PAGE) {
            List<WorkflowAction> page = actions.getList(WORKFLOW_ACTION, filter, ListOrder.ascending("acted_at"), DECISION_PAGE, offset);
            all.addAll(page);
            if (page.size() < DECISION_PAGE) return all;
        }
    }

    private static final int DECISION_PAGE = 5_000;

    /** Decisions one person made, newest first. */
    List<WorkflowAction> decidedBy(String email, int limit, int offset) {
        return actions.getList(WORKFLOW_ACTION, List.of(new FilterCriterion("completed_by", SqlFilterOperator.EQ, email)),
                ListOrder.descending("acted_at"), limit, offset);
    }

    /** Every decision on one record, oldest first; bounded. */
    List<WorkflowAction> history(String documentType, String recordId) {
        return actions.getList(WORKFLOW_ACTION, List.of(
                new FilterCriterion(WorkflowAction.REFERENCE_TYPE, SqlFilterOperator.EQ, documentType),
                new FilterCriterion(WorkflowAction.REFERENCE_ID, SqlFilterOperator.EQ, recordId)), ListOrder.ascending("acted_at"), 2000, 0);
    }

    /** The decision taken with this stored request key, which already includes who sent it. */
    Optional<WorkflowAction> byKey(String key) {
        return actions.getList(WORKFLOW_ACTION, List.of(new FilterCriterion(WorkflowAction.IDEMPOTENCY_KEY, SqlFilterOperator.EQ, key)), 1, 0)
                .stream().findFirst();
    }

    WorkflowAction insert(WorkflowAction action) {
        action.setResourceType(WORKFLOW_ACTION);
        return actions.insert(WORKFLOW_ACTION, action);
    }

    WorkflowAction save(WorkflowAction action) {
        return actions.save(action);
    }
}
