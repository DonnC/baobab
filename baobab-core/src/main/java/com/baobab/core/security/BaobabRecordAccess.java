package com.baobab.core.security;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.RecordShare;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.RecordSelection;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which records the current user may reach, in one place for lists, counts, single records, saves and files.
 *
 * <p>A record is within reach when every {@link BaobabRecordScope} that is a boundary includes it, and either the
 * user's role allows the action and the remaining scopes include it, or it is shared with them or a role they hold.
 * A share allows {@link #READ}, and {@link #WRITE} when it is an Edit share. Every other action, including deleting
 * and a document's own methods, needs the role.</p>
 *
 * <p>A share the framework made itself (shared by {@link BaobabConstants#DEFAULT_ACTOR}), such as a workflow asking
 * someone in another branch to decide a request, also reaches past boundaries: a person can't share across a
 * boundary, but the work Baobab routes to them is always theirs to open.</p>
 *
 * <p>Comments and versions follow the record they are about.</p>
 *
 * <p>A share with a relation (reviewer, auditor) also allows the actions the document's relation rules give that
 * relation at the record's current stage ({@link BaobabRelationRules}). Those are the document's own actions, such as
 * approve; reading comes with the share, and changing or deleting stays with roles and Edit shares.</p>
 */
@Component
public class BaobabRecordAccess {
    public static final String READ = "READ";
    public static final String WRITE = "WRITE";
    /** Access through roles and scopes alone, ignoring shares. The caller checks the role's action itself. */
    public static final String DIRECT = "DIRECT";

    /** The action a role needs to share a document type's records. */
    public static final String SHARE = "share";
    /** The right to export a document type's rows to a file (CSV, Excel or PDF), granted like a document's own action. */
    public static final String EXPORT = "export";

    private record Source(String typeField, String idField) {}

    private static final Map<String, Source> FOLLOWS = Map.of(
            BaobabConstants.Resources.VERSION, new Source(BaobabConstants.VersionFields.REFERENCE_TYPE, BaobabConstants.VersionFields.REFERENCE_ID),
            BaobabConstants.Resources.COMMENT, new Source("reference_type", "reference_id"));
    /** A comment may be about a comment; a longer chain than this is not followed. */
    private static final int MAX_DEPTH = 4;

    private final BaobabSecurityService security;
    private final BaobabRecordScopes scopes;
    private final BResourceRegistry registry;
    private final DocumentService<BaobabDocument> documents;
    private final BaobabRelationRules relations;
    private final ObjectProvider<BaobabRecordStage> stages;

    /** A person holds at most this many relations to one record that a check looks at. */
    static final int MAX_RELATIONS_READ = 20;

    public BaobabRecordAccess(BaobabSecurityService security, BaobabRecordScopes scopes, BResourceRegistry registry,
            DocumentService<BaobabDocument> documents, BaobabRelationRules relations, ObjectProvider<BaobabRecordStage> stages) {
        this.security = security;
        this.scopes = scopes;
        this.registry = registry;
        this.documents = documents;
        this.relations = relations;
        this.stages = stages;
    }

    /** Whether the user may {@code action} any record of this type: by role, or because at least one is shared with them. */
    public boolean canReach(String type, String action) {
        return security.hasDocumentPermission(type, action)
                || sharing(type, action) && !documents.getList(BaobabConstants.Resources.RECORD_SHARE, shares(type, action), 1, 0).isEmpty();
    }

    /** Whether the user may see this type's form: they can open a record of it, or of a document that has it as a table. */
    public boolean canOpenForm(String type) {
        return canReach(type, READ) || registry.listAll().stream()
                .filter(parent -> parent.fields().stream().anyMatch(field -> field.fieldtype() == BFieldType.TABLE && type.equals(field.options())))
                .anyMatch(parent -> canReach(parent.resourceName(), READ));
    }

    public List<FilterCriterion> conditions(String type, String action) {
        return conditions(type, action, List.of());
    }

    /**
     * Conditions that keep a list within reach, to add to the {@code requested} ones. Check {@link #canReach} first.
     * A list of comments or versions requested for one record needs access to that record; any other shows only those
     * of types the user reads in full, because a scope cannot be applied to another table's rows.
     */
    public List<FilterCriterion> conditions(String type, String action, List<FilterCriterion> requested) {
        List<FilterCriterion> own = own(type, action);
        Source source = FOLLOWS.get(type);
        if (source == null || isSystem()) {
            return own;
        }
        Object sourceType = equalTo(requested, source.typeField());
        Object sourceId = equalTo(requested, source.idField());
        if (sourceType != null && sourceId != null && reachesSource(type, sourceType.toString(), sourceId.toString(), 0)) {
            return own;
        }
        List<String> all = registry.listAll().stream().map(BResourceDefinition::resourceName).toList();
        List<String> open = all.stream().filter(this::readsInFull).toList();
        if (open.size() == all.size()) {
            return own;
        }
        List<FilterCriterion> conditions = new ArrayList<>(own);
        conditions.add(new FilterCriterion(source.typeField(), SqlFilterOperator.IN,
                open.stream().filter(name -> !FOLLOWS.containsKey(name)).toList()));
        return conditions;
    }

    /** Whether the user may {@code action} this record. {@link #DIRECT} means opening it without a share. */
    public boolean allows(String type, String action, BaobabDocument record) {
        String needed = DIRECT.equals(action) ? READ : action;
        return (isSystem() || security.hasDocumentPermission(type, needed) || sharing(type, action))
                && within(type, action, record)
                || relationAllows(type, action, record);
    }

    /**
     * As {@link #allows}, for a record named by its name or id, such as {@code hasPermission(#id, 'Task', 'WRITE')}.
     * A record that does not exist, or that the user cannot reach, is not allowed.
     */
    public boolean allows(String type, String action, String nameOrId) {
        if (nameOrId == null || nameOrId.isBlank() || registry.find(type).isEmpty()) return false;
        return documents.getDocument(type, nameOrId.trim()).map(record -> allows(type, action, record)).orElse(false);
    }

    /**
     * Whether a relation the user holds to this record allows {@code action} at its current stage. Reading is not
     * asked here: a relation's share already lets them open the record. The record must be within their reach.
     */
    public boolean relationAllows(String type, String action, BaobabDocument record) {
        String wanted = BaobabDocumentPermission.normalizeAction(action);
        if (DIRECT.equalsIgnoreCase(action) || BaobabRelationRules.RESERVED.contains(wanted) || !relations.declares(type)
                || record == null || record.getId() == null || relations.grantingEver(type, wanted).isEmpty()) {
            return false;
        }
        Set<String> held = held(type, record);
        if (held.isEmpty()) return false;
        Optional<BaobabRecordStage.Stage> stage = stage(type, record);
        String state = stage.map(BaobabRecordStage.Stage::state).orElse(null);
        String kind = stage.map(BaobabRecordStage.Stage::kind).orElse(null);
        boolean granted = held.stream().map(name -> relations.rule(type, name)).flatMap(Optional::stream)
                .anyMatch(rule -> rule.actions(state, kind).contains(wanted));
        return granted && within(type, READ, record);
    }

    /** The relations the user, or a role they hold, has to this record now, such as reviewer. */
    public Set<String> held(String type, BaobabDocument record) {
        if (record == null || record.getId() == null || !relations.declares(type)) return Set.of();
        List<FilterCriterion> filters = new ArrayList<>(activeShares());
        filters.add(new FilterCriterion(RecordShare.REF_TYPE, SqlFilterOperator.EQ, type));
        filters.add(new FilterCriterion(RecordShare.REF_ID, SqlFilterOperator.EQ, record.getId().toString()));
        filters.add(new FilterCriterion(RecordShare.RELATION, SqlFilterOperator.NE, null));
        Set<String> held = new TreeSet<>();
        for (BaobabDocument share : documents.getList(BaobabConstants.Resources.RECORD_SHARE, filters, MAX_RELATIONS_READ, 0)) {
            Object relation = share.fieldValue(RecordShare.RELATION);
            if (relation != null && !relation.toString().isBlank()) held.add(relation.toString());
        }
        return held;
    }

    private Optional<BaobabRecordStage.Stage> stage(String type, BaobabDocument record) {
        BaobabRecordStage provider = stages.getIfAvailable();
        return provider == null ? Optional.empty() : provider.stage(type, record);
    }

    /** As {@link #allows}, for callers that have already checked the type with {@link #canReach} or a role action. */
    public boolean within(String type, String action, BaobabDocument record) {
        return within(type, action, record, 0);
    }

    private boolean within(String type, String action, BaobabDocument record, int depth) {
        if (isSystem()) {
            return true;
        }
        List<FilterCriterion> conditions = new ArrayList<>(own(type, action));
        if (!conditions.isEmpty()) {
            // By id when known: the primary key finds the one row, so a share or scope condition is tested once,
            // not across the workspace's records.
            conditions.add(record.getId() != null ? new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.EQ, record.getId())
                    : new FilterCriterion("name", SqlFilterOperator.EQ, record.getName()));
            if (documents.getList(type, conditions, 1, 0).isEmpty()) {
                return false;
            }
        }
        Source source = FOLLOWS.get(type);
        return source == null || reachesSource(type, text(record.fieldValue(source.typeField())), text(record.fieldValue(source.idField())), depth);
    }

    private List<FilterCriterion> own(String type, String action) {
        if (isSystem()) {
            return List.of();
        }
        List<FilterCriterion> boundary = scopes.conditions(type, false);
        List<FilterCriterion> conditions = new ArrayList<>();
        if (!boundary.isEmpty() && sharing(type, action)) {
            conditions.add(FilterCriterion.anyOf(boundary, List.of(sharedByFramework(type, action))));
        } else {
            conditions.addAll(boundary);
        }
        List<FilterCriterion> shareable = scopes.conditions(type, true);
        if (!sharing(type, action)) {
            conditions.addAll(shareable);
        } else if (!security.hasDocumentPermission(type, action)) {
            conditions.add(shared(type, action));
        } else if (!shareable.isEmpty()) {
            conditions.add(FilterCriterion.anyOf(shareable, List.of(shared(type, action))));
        }
        return conditions;
    }

    private boolean sharing(String type, String action) {
        return (READ.equals(action) || WRITE.equals(action))
                && registry.find(type).filter(BResourceDefinition::shareable).isPresent();
    }

    private FilterCriterion shared(String type, String action) {
        return new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.IN_RECORDS,
                new RecordSelection(BaobabConstants.Resources.RECORD_SHARE, RecordShare.REF_ID, shares(type, action)));
    }

    /** Shares Baobab made itself (workflow approvers), which reach past boundaries. */
    private FilterCriterion sharedByFramework(String type, String action) {
        List<FilterCriterion> filters = new ArrayList<>(shares(type, action));
        filters.add(new FilterCriterion(RecordShare.SHARED_BY, SqlFilterOperator.EQ, BaobabConstants.DEFAULT_ACTOR));
        return new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.IN_RECORDS,
                new RecordSelection(BaobabConstants.Resources.RECORD_SHARE, RecordShare.REF_ID, filters));
    }

    /** The user's shares of this type that allow the action now. */
    private List<FilterCriterion> shares(String type, String action) {
        List<FilterCriterion> filters = new ArrayList<>(activeShares());
        filters.add(new FilterCriterion(RecordShare.REF_TYPE, SqlFilterOperator.EQ, type));
        if (WRITE.equals(action)) {
            filters.add(new FilterCriterion(RecordShare.ACCESS, SqlFilterOperator.EQ, RecordShare.EDIT));
        }
        return filters;
    }

    /** Whether this record is shared with the current user, or a role they hold, by a share that has not ended. */
    public boolean sharedWithMe(String type, String id) {
        List<FilterCriterion> filters = new ArrayList<>(activeShares());
        filters.add(new FilterCriterion(RecordShare.REF_TYPE, SqlFilterOperator.EQ, type));
        filters.add(new FilterCriterion(RecordShare.REF_ID, SqlFilterOperator.EQ, id));
        return !documents.getList(BaobabConstants.Resources.RECORD_SHARE, filters, 1, 0).isEmpty();
    }

    /** Matches shares with the current user, or a role they hold, that have not ended. */
    public List<FilterCriterion> activeShares() {
        return List.of(
                new FilterCriterion(RecordShare.RECIPIENT_ID, SqlFilterOperator.IN, security.currentSnapshot().principals()),
                FilterCriterion.anyOf(
                        List.of(new FilterCriterion(RecordShare.EXPIRES_AT, SqlFilterOperator.EQ, null)),
                        List.of(new FilterCriterion(RecordShare.EXPIRES_AT, SqlFilterOperator.GT, Instant.now()))));
    }

    private boolean reachesSource(String follower, String type, String id, int depth) {
        if (type.isEmpty() || id.isEmpty()) {
            return true;
        }
        if (depth >= MAX_DEPTH) {
            return false;
        }
        boolean full = readsInFull(type);
        if (registry.find(type).isEmpty()) {
            return full;
        }
        if (full && !FOLLOWS.containsKey(type)) {
            return true; // Also the history of a record deleted since.
        }
        Optional<BaobabDocument> record = documents.getDocument(type, id);
        if (record.isEmpty()) {
            return full && registry.listAll().stream().allMatch(definition -> readsInFull(definition.resourceName()));
        }
        // Versions hold the record's id, so a name that happens to match is not their record.
        boolean exact = !BaobabConstants.Resources.VERSION.equals(follower)
                || record.get().getId() != null && record.get().getId().toString().equalsIgnoreCase(id);
        return exact && (security.hasDocumentPermission(type, READ) || sharing(type, READ)) && within(type, READ, record.get(), depth + 1);
    }

    private boolean readsInFull(String type) {
        return security.hasDocumentPermission(type, READ) && scopes.conditions(type).isEmpty();
    }

    private static Object equalTo(List<FilterCriterion> filters, String field) {
        return filters.stream().filter(filter -> filter.field().equals(field) && filter.operator() == SqlFilterOperator.EQ)
                .map(FilterCriterion::value).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    private static boolean isSystem() {
        return TenantContext.current().map(TenantExecution::systemMode).orElse(false);
    }
}
