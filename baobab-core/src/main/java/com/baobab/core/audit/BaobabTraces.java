package com.baobab.core.audit;

import com.baobab.core.exception.ErrorCodes;
import com.baobab.core.exception.ErrorCode;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Finds the exceptions and activity behind a reference someone was shown. The current user's permissions, record
 * scopes and field policies apply.
 */
@Component
public class BaobabTraces {
    /** Key of an event's details holding the {@link BaobabReference#issue} of the failure. */
    public static final String ISSUE_DETAIL = "issue";
    private static final int LIMIT = 50;
    private static final int MAX_LENGTH = 1000;
    /** Seconds allowed between the clocks and queues that record one failure. */
    private static final int CLOCK_SLACK = 60;

    private static final List<String> EXCEPTION_FIELDS = List.of("name", "title", "level", "source", "error_code",
            "root_cause", "origin", "occurrences", "last_seen", "created_at", "request_path", "request_id");
    private static final List<String> ACTIVITY_FIELDS = List.of("name", AuditFields.OCCURRED_AT, AuditFields.ACTION,
            AuditFields.CATEGORY, AuditFields.OUTCOME, AuditFields.ACTOR, AuditFields.REFERENCE_TYPE, AuditFields.REFERENCE_ID,
            AuditFields.REFERENCE_NAME, AuditFields.REQUEST_ID, AuditFields.REASON_CODE, AuditFields.HTTP_METHOD,
            AuditFields.REQUEST_PATH, AuditFields.HTTP_STATUS);

    private final BaobabRecordAccess access;
    private final BaobabFieldPolicies policies;
    private final BaobabSecurityService security;
    private final BResourceRegistry registry;
    private final ErrorCodes codes;
    private final DocumentService<BaobabDocument> documents;

    public BaobabTraces(BaobabRecordAccess access, BaobabFieldPolicies policies, BaobabSecurityService security,
            BResourceRegistry registry, ErrorCodes codes, DocumentService<BaobabDocument> documents) {
        this.access = access;
        this.policies = policies;
        this.security = security;
        this.registry = registry;
        this.codes = codes;
        this.documents = documents;
    }

    /**
     * Searches by a {@link BaobabReference}, alone or inside a pasted message, by an error code such as
     * {@code BB-32}, or by the request id a client sent itself.
     */
    public BaobabTrace find(String text) {
        String query = text == null ? "" : text.strip();
        if (query.isEmpty() || query.length() > MAX_LENGTH) {
            throw new BaobabValidationException("Give the reference to trace.");
        }
        boolean exceptions = access.canReach(Resources.EXCEPTION_LOG, BaobabRecordAccess.READ);
        boolean activity = access.canReach(Resources.AUDIT_EVENT, BaobabRecordAccess.READ);
        ErrorCode code = codes.find(query).orElse(null);
        if (code != null) {
            // Anyone may look up what a code means; when it happened is for those who read the logs.
            return new BaobabTrace(code.code(), code,
                    exceptions ? exceptions(equal("error_code", code.code())) : List.of(),
                    activity ? activity(List.of(equal(AuditFields.REASON_CODE, code.code()))) : List.of());
        }
        if (!exceptions && !activity) {
            throw new BaobabPermissionDeniedException("Not permitted to read exceptions or activity");
        }
        String reference = BaobabReference.find(query).orElse(query);
        if (reference.startsWith(BaobabReference.ISSUE + "-")) {
            return issue(reference, exceptions, activity);
        }
        List<Map<String, Object>> events = activity ? activity(List.of(equal(AuditFields.REQUEST_ID, reference))) : List.of();
        if (events.isEmpty() && activity && BaobabReference.find(query).isEmpty()) {
            events = activity(List.of(equal(AuditFields.EXTERNAL_REQUEST_ID, reference)));
        }
        return new BaobabTrace(reference, null, exceptions ? exceptionsOf(reference, events) : List.of(), events);
    }

    /** The entry of this request, or the one its failure was counted on when it had happened before. */
    private List<Map<String, Object>> exceptionsOf(String reference, List<Map<String, Object>> events) {
        Map<Object, Map<String, Object>> found = new LinkedHashMap<>();
        exceptions(equal("request_id", reference)).forEach(entry -> found.put(entry.get("name"), entry));
        Set<String> issues = new LinkedHashSet<>();
        for (Map<String, Object> event : events) {
            if (event.get(ISSUE_DETAIL) instanceof String issue) issues.add(issue);
        }
        for (String issue : issues) {
            // The entry that was current when this request failed, not every time the failure came back.
            Instant failed = instant(events.getFirst().get(AuditFields.OCCURRED_AT));
            exceptions(fingerprint(issue)).stream()
                    .filter(entry -> !instant(entry.get("last_seen")).isBefore(failed.minusSeconds(CLOCK_SLACK)))
                    .reduce((newer, older) -> older).ifPresent(entry -> found.putIfAbsent(entry.get("name"), entry));
        }
        return List.copyOf(found.values());
    }

    private BaobabTrace issue(String reference, boolean exceptions, boolean activity) {
        List<Map<String, Object>> entries = exceptions ? exceptions(fingerprint(reference)) : List.of();
        List<Map<String, Object>> events = List.of();
        if (activity && !entries.isEmpty()) {
            // Details have no index, so the search stays within the time the failure was seen.
            Instant first = entries.stream().map(entry -> instant(entry.get("created_at"))).min(Comparator.naturalOrder()).orElseThrow();
            events = activity(List.of(
                    equal(AuditFields.OUTCOME, AuditOutcome.FAILED.name()),
                    new FilterCriterion(AuditFields.DETAILS, SqlFilterOperator.LIKE, "%" + reference + "%"),
                    new FilterCriterion(AuditFields.OCCURRED_AT, SqlFilterOperator.GTE, first.minusSeconds(CLOCK_SLACK))));
        }
        return new BaobabTrace(reference, null, entries, events);
    }

    private List<Map<String, Object>> exceptions(FilterCriterion filter) {
        return rows(Resources.EXCEPTION_LOG, null, List.of(filter), "last_seen").stream().map(row -> {
            Map<String, Object> entry = pick(row, EXCEPTION_FIELDS);
            if (row.get("fingerprint") instanceof String fingerprint && !fingerprint.isBlank()) {
                entry.put(ISSUE_DETAIL, BaobabReference.issue(fingerprint));
            }
            return entry;
        }).toList();
    }

    private List<Map<String, Object>> activity(List<FilterCriterion> filters) {
        List<Map<String, Object>> events = new ArrayList<>(events(null, filters));
        if (security.hasDocumentPermission(Resources.AUDIT_EVENT, AuditFields.READ_INSTALLATION)) {
            events(AuditFields.INSTALLATION_SCOPE, filters).forEach(event -> {
                event.put("installation", true);
                events.add(event);
            });
        }
        events.sort(Comparator.comparing(event -> instant(event.get(AuditFields.OCCURRED_AT))));
        return events;
    }

    private List<Map<String, Object>> events(String partition, List<FilterCriterion> filters) {
        return new ArrayList<>(rows(Resources.AUDIT_EVENT, partition, filters, AuditFields.OCCURRED_AT).stream().map(row -> {
            Map<String, Object> event = pick(row, ACTIVITY_FIELDS);
            if (row.get(AuditFields.DETAILS) instanceof String details && !details.isBlank()
                    && BaobabJsonUtils.toMap(details).get(ISSUE_DETAIL) instanceof String issue) {
                event.put(ISSUE_DETAIL, issue);
            }
            return event;
        }).toList());
    }

    /** Newest first. A partition changes only where the events are kept, never whose rights apply. */
    private List<Map<String, Object>> rows(String type, String partition, List<FilterCriterion> requested, String newestBy) {
        Set<String> hidden = policies.unreadableFields(registry.getRequired(type));
        if (requested.stream().anyMatch(filter -> hidden.contains(filter.field()))) {
            return List.of();
        }
        List<FilterCriterion> filters = new ArrayList<>(access.conditions(type, BaobabRecordAccess.READ));
        filters.addAll(requested);
        Supplier<List<Map<String, Object>>> read = () -> documents
                .getList(type, filters, ListOrder.descending(newestBy), LIMIT, 0).stream()
                .map(document -> policies.beforeResponse(type, new LinkedHashMap<>(documents.toDocumentMap(type, document))))
                .toList();
        if (partition == null) {
            return read.get();
        }
        TenantExecution reader = TenantContext.requireCurrent();
        return TenantContext.callAs(new TenantExecution(partition, reader.userId(), reader.roles(), false), read);
    }

    private static Map<String, Object> pick(Map<String, Object> row, List<String> fields) {
        Map<String, Object> picked = new LinkedHashMap<>();
        fields.forEach(field -> {
            if (row.get(field) != null) picked.put(field, row.get(field));
        });
        return picked;
    }

    static Instant instant(Object value) {
        return switch (value) {
            case Instant instant -> instant;
            case OffsetDateTime moment -> moment.toInstant();
            case Date date -> Instant.ofEpochMilli(date.getTime());
            case String text when !text.isBlank() -> Instant.parse(text);
            case null, default -> Instant.EPOCH;
        };
    }

    private static FilterCriterion equal(String field, String value) {
        return new FilterCriterion(field, SqlFilterOperator.EQ, value);
    }

    private static FilterCriterion fingerprint(String issue) {
        return new FilterCriterion("fingerprint", SqlFilterOperator.LIKE,
                issue.substring(issue.indexOf('-') + 1).toLowerCase(Locale.ROOT) + "%");
    }
}
