package com.baobab.core.audit;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabConstants.Resources;
import com.baobab.core.utils.BaobabJsonUtils;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** What people did and what happened to records: an app's own events, and the timelines made of everything recorded. */
@Component
public class BaobabActivity {
    /** Steps a timeline holds. */
    public static final int LIMIT = 500;
    /** Steps without a recorded sign-in belong together until this much time passes between two of them. */
    private static final Duration IDLE = Duration.ofMinutes(30);

    private final AuditRecorder recorder;
    private final DocumentService<BaobabDocument> documents;
    private final BaobabSecurityService security;
    private final BaobabRecordAccess access;
    private final BaobabFieldPolicies policies;
    private final BResourceRegistry registry;

    public BaobabActivity(AuditRecorder recorder, DocumentService<BaobabDocument> documents, BaobabSecurityService security,
            BaobabRecordAccess access, BaobabFieldPolicies policies, BResourceRegistry registry) {
        this.recorder = recorder;
        this.documents = documents;
        this.security = security;
        this.access = access;
        this.policies = policies;
        this.registry = registry;
    }

    /** An event to describe and then record. Name it after the app and what happened: {@code loan.approved}. */
    public ActivityEvent event(String action) {
        return new ActivityEvent(recorder, action);
    }

    /** Records that {@code action} happened to this record, once the transaction commits. */
    public void record(String action, BaobabDocument document) {
        event(action).about(document).record();
    }

    /**
     * The newest event about this record whose action is {@code action}, or starts with it when it ends in {@code *}:
     * {@code latest(loan, "loan.*")} tells where a loan is. It reads for the app, whatever the current user may read.
     */
    public Optional<ActivityStep> latest(BaobabDocument document, String action) {
        return history(document, action, 1).stream().findFirst();
    }

    /** The events {@link #latest} chooses from, newest first. */
    public List<ActivityStep> history(BaobabDocument document, String action, int limit) {
        String type = document.getResourceType() != null ? document.getResourceType() : document.getClass().getSimpleName();
        FilterCriterion named = action.endsWith("*")
                ? new FilterCriterion(AuditFields.ACTION, SqlFilterOperator.LIKE, escaped(action.substring(0, action.length() - 1)) + "%")
                : equal(AuditFields.ACTION, action);
        return documents.getList(Resources.AUDIT_EVENT, List.of(equal(AuditFields.REFERENCE_TYPE, type),
                        equal(AuditFields.REFERENCE_ID, document.getId().toString()), named),
                        ListOrder.descending(AuditFields.OCCURRED_AT), Math.clamp(limit, 1, LIMIT), 0).stream()
                .map(event -> documents.toDocumentMap(Resources.AUDIT_EVENT, event))
                .filter(row -> !action.endsWith("*") || text(row, AuditFields.ACTION).startsWith(action.substring(0, action.length() - 1)))
                .map(row -> step(row, Map.of())).toList();
    }

    /**
     * Everything recorded for a person or a record in a time range. Needs the {@code replay} permission on Audit Event;
     * record scopes and field policies apply, and looking is itself recorded.
     */
    public ActivityTimeline timeline(ActivityQuery query) {
        if (!security.hasDocumentPermission(Resources.AUDIT_EVENT, BaobabRecordAccess.READ)
                || !security.hasDocumentPermission(Resources.AUDIT_EVENT, AuditFields.REPLAY)) {
            throw new BaobabPermissionDeniedException("Not permitted to replay activity");
        }
        Set<String> hidden = policies.unreadableFields(registry.getRequired(Resources.AUDIT_EVENT));
        List<FilterCriterion> filters = new ArrayList<>(access.conditions(Resources.AUDIT_EVENT, BaobabRecordAccess.READ));
        if (query.documentId() != null) {
            filters.add(equal(AuditFields.REFERENCE_TYPE, query.documentType()));
            filters.add(equal(AuditFields.REFERENCE_ID, query.documentId()));
        }
        if (query.actor() != null) {
            // Work they started counts as theirs, such as a job that runs as the system.
            filters.add(FilterCriterion.anyOf(List.of(equal(AuditFields.ACTOR, query.actor())), List.of(equal(AuditFields.INITIATOR, query.actor()))));
        }
        if (query.session() != null) filters.add(equal(AuditFields.SESSION, query.session()));
        filters.add(new FilterCriterion(AuditFields.OCCURRED_AT, SqlFilterOperator.GTE, query.from()));
        filters.add(new FilterCriterion(AuditFields.OCCURRED_AT, SqlFilterOperator.LTE, query.to()));
        if (hidden.contains(AuditFields.ACTOR) || hidden.contains(AuditFields.INITIATOR) || hidden.contains(AuditFields.REFERENCE_ID)) {
            throw new BaobabPermissionDeniedException("Not permitted to replay activity");
        }
        record(query);

        List<Map<String, Object>> rows = documents.getList(Resources.AUDIT_EVENT, filters,
                        ListOrder.ascending(AuditFields.OCCURRED_AT), LIMIT + 1, 0).stream()
                .map(event -> policies.beforeResponse(Resources.AUDIT_EVENT,
                        new LinkedHashMap<>(documents.toDocumentMap(Resources.AUDIT_EVENT, event))))
                .collect(Collectors.toCollection(ArrayList::new));
        boolean more = rows.size() > LIMIT;
        if (more) rows.removeLast();
        Map<String, Map<String, Object>> versions = versions(rows);
        List<ActivityStep> steps = withoutEnvelopes(rows).stream().map(row -> step(row, versions)).toList();
        return sessions(query, steps, more);
    }

    private void record(ActivityQuery query) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (query.actor() != null) details.put("person", query.actor());
        details.put("from", query.from().toString());
        details.put("to", query.to().toString());
        recorder.record(AuditEventRequest.builder().action(AuditFields.ACTIVITY_REPLAYED).category(AuditCategory.SECURITY)
                .referenceType(query.documentType()).referenceId(query.documentId()).source("activity").details(details).build());
    }

    /** A request that worked adds nothing to what it did, when that is recorded too. */
    private static List<Map<String, Object>> withoutEnvelopes(List<Map<String, Object>> rows) {
        Set<String> told = rows.stream().filter(row -> !AuditFields.HTTP_REQUEST.equals(row.get(AuditFields.ACTION)))
                .map(row -> text(row, AuditFields.REQUEST_ID)).filter(Objects::nonNull).collect(Collectors.toSet());
        return rows.stream().filter(row -> !(AuditFields.HTTP_REQUEST.equals(row.get(AuditFields.ACTION))
                && AuditOutcome.COMPLETED.name().equals(row.get(AuditFields.OUTCOME))
                && told.contains(text(row, AuditFields.REQUEST_ID)))).toList();
    }

    /** The change history behind the steps by name, within what the reader may see of it. */
    private Map<String, Map<String, Object>> versions(List<Map<String, Object>> rows) {
        List<String> names = rows.stream().map(row -> text(details(row), AuditFields.VERSION_ID)).filter(Objects::nonNull).distinct().toList();
        if (names.isEmpty() || !access.canReach(Resources.VERSION, BaobabRecordAccess.READ)) {
            return Map.of();
        }
        List<FilterCriterion> filters = new ArrayList<>(access.conditions(Resources.VERSION, BaobabRecordAccess.READ));
        filters.add(new FilterCriterion(BaobabConstants.FIELD_NAME, SqlFilterOperator.IN, names));
        Map<String, Map<String, Object>> versions = new HashMap<>();
        for (BaobabDocument version : documents.getList(Resources.VERSION, filters, names.size(), 0)) {
            versions.put(version.getName(), policies.beforeResponse(Resources.VERSION,
                    new LinkedHashMap<>(documents.toDocumentMap(Resources.VERSION, version))));
        }
        return versions;
    }

    private ActivityStep step(Map<String, Object> row, Map<String, Map<String, Object>> versions) {
        Map<String, Object> details = new LinkedHashMap<>(details(row));
        Map<String, Object> version = versions.get(String.valueOf(details.remove(AuditFields.VERSION_ID)));
        String type = text(row, AuditFields.REFERENCE_TYPE);
        return new ActivityStep(text(row, "name"), BaobabTraces.instant(row.get(AuditFields.OCCURRED_AT)), text(row, AuditFields.ACTION),
                text(row, AuditFields.LABEL), text(row, AuditFields.CATEGORY), text(row, AuditFields.OUTCOME), text(row, AuditFields.ACTOR),
                type, text(row, AuditFields.REFERENCE_ID), text(row, AuditFields.REFERENCE_NAME), text(row, AuditFields.HTTP_METHOD),
                text(row, AuditFields.REQUEST_PATH), text(row, AuditFields.REASON_CODE), text(row, AuditFields.REQUEST_ID),
                text(row, AuditFields.SESSION), text(row, AuditFields.CLIENT_IP), text(row, AuditFields.USER_AGENT),
                details, version == null ? List.of() : changes(type, version.get(BaobabConstants.VersionFields.CHANGES)));
    }

    private List<ActivityStep.Change> changes(String type, Object stored) {
        Map<String, Object> changes = stored instanceof String text ? text.isBlank() ? Map.of() : BaobabJsonUtils.toMap(text)
                : stored instanceof Map<?, ?> map ? map.entrySet().stream().collect(LinkedHashMap::new,
                        (all, entry) -> all.put(String.valueOf(entry.getKey()), entry.getValue()), Map::putAll) : Map.of();
        Map<String, String> labels = new HashMap<>();
        registry.find(type).ifPresent(definition -> {
            for (BFieldDefinition field : definition.fields()) labels.put(field.fieldname(), field.label());
        });
        List<ActivityStep.Change> read = new ArrayList<>();
        changes.forEach((field, change) -> {
            if (change instanceof Map<?, ?> values) {
                read.add(new ActivityStep.Change(field, Objects.requireNonNullElse(labels.get(field), field), values.get("old"), values.get("new")));
            }
        });
        return read;
    }

    private static ActivityTimeline sessions(ActivityQuery query, List<ActivityStep> steps, boolean more) {
        Map<String, List<ActivityStep>> groups = new LinkedHashMap<>();
        Map<String, String> open = new HashMap<>();
        Map<String, Instant> last = new HashMap<>();
        List<ActivityStep> placed = new ArrayList<>();
        for (ActivityStep step : steps) {
            String id = step.session();
            if (id == null) {
                String actor = String.valueOf(step.actor());
                Instant before = last.get(actor);
                if (!open.containsKey(actor) || AuditFields.AUTH_LOGIN.equals(step.action())
                        || before != null && Duration.between(before, step.at()).compareTo(IDLE) > 0) {
                    open.put(actor, "~" + (groups.size() + 1));
                }
                id = open.get(actor);
                last.put(actor, step.at());
                if (AuditFields.AUTH_LOGOUT.equals(step.action())) open.remove(actor);
            }
            groups.computeIfAbsent(id, key -> new ArrayList<>()).add(step);
            placed.add(step.in(id));
        }
        List<ActivityTimeline.Session> sessions = groups.entrySet().stream().map(group -> {
            ActivityStep first = group.getValue().getFirst();
            return new ActivityTimeline.Session(group.getKey(), first.actor(), first.at(), group.getValue().getLast().at(),
                    first.clientIp(), first.userAgent(), group.getKey().startsWith("~"));
        }).toList();
        return new ActivityTimeline(query.from(), query.to(), sessions, placed, more);
    }

    private static Map<String, Object> details(Map<String, Object> row) {
        return row.get(AuditFields.DETAILS) instanceof String text && !text.isBlank() ? BaobabJsonUtils.toMap(text) : Map.of();
    }

    private static String text(Map<String, Object> row, String field) {
        return row.get(field) == null ? null : row.get(field).toString();
    }

    private static FilterCriterion equal(String field, String value) {
        return new FilterCriterion(field, SqlFilterOperator.EQ, value);
    }

    /** Only broadens on wildcards an action cannot hold; {@link #history} checks the prefix itself. */
    private static String escaped(String prefix) {
        return prefix.replace("%", "");
    }
}
