package com.baobab.core.persistence;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BTreeSettings;
import com.baobab.core.metadata.FieldStorage;

import com.baobab.core.utils.BaobabConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Builds the safe, metadata-aware list query skeleton for tenant-scoped resources.
 */
public class BaobabListQueryPlanner {

    private final BResourceRegistry resourceRegistry;
    private final BaobabSqlDialect sqlDialect;

    public BaobabListQueryPlanner() {
        this(null, BaobabSqlDialect.POSTGRESQL);
    }

    public BaobabListQueryPlanner(BResourceRegistry resourceRegistry) {
        this(resourceRegistry, BaobabSqlDialect.POSTGRESQL);
    }

    public BaobabListQueryPlanner(BaobabSqlDialect sqlDialect) {
        this(null, sqlDialect);
    }

    public BaobabListQueryPlanner(BResourceRegistry resourceRegistry, BaobabSqlDialect sqlDialect) {
        this.resourceRegistry = resourceRegistry;
        this.sqlDialect = sqlDialect == null ? BaobabSqlDialect.POSTGRESQL : sqlDialect;
    }

    public BaobabSqlDialect sqlDialect() {
        return sqlDialect;
    }

    /** Finds a record's place in its tree, for the "descendant of" filter. */
    public interface TreeLocator<N extends TreeLocator.Place> {
        /** A record's id and the path every record under it starts with. */
        interface Place {
            UUID id();
            String below();
        }

        Optional<N> locate(BResourceDefinition definition, String tenantId, String nameOrId);

        /** The ids of every record under {@code place}, or empty when there are more than {@code max}. */
        default Optional<List<UUID>> idsUnder(BResourceDefinition definition, String tenantId, Place place, int max) {
            return Optional.empty();
        }

        /** Whether {@code select} (a whole list query without order or limit) returns at most {@code max} rows. */
        default boolean fewRows(String select, List<Object> parameters, int max) {
            return false;
        }
    }

    /** Units (or other tree records) bound as one array of ids rather than a sub-select, up to this many. */
    public static final int MAX_BOUND_TREE_IDS = 20_000;
    /** At or below this many matching rows, sorting them beats walking the newest-first index. */
    private static final int FEW_ROWS = 1_000;
    /** Set while one list is planned when it has a tree filter on a Link; read and cleared by the planner. */
    private static final ThreadLocal<Boolean> TREE_LINK = new ThreadLocal<>();

    private volatile TreeLocator<?> treeLocator;

    /** Set once by the framework's tree service. */
    public void treeLocator(TreeLocator<?> locator) {
        this.treeLocator = locator;
    }

    public ListQueryPlan planListQuery(
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            int limit,
            int offset,
            String tenantId
    ) {
        return planListQuery(definition, filters, limit, offset, tenantId, true);
    }

    public ListQueryPlan planListQuery(
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            int limit,
            int offset,
            String tenantId,
            boolean enforceTenantScope
    ) {
        return planListQuery(definition, filters, limit, offset, tenantId, enforceTenantScope, false);
    }

    /** Lists the most recently changed first unless {@code oldestFirst}, which suits queues processed in arrival order. */
    public ListQueryPlan planListQuery(
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            int limit,
            int offset,
            String tenantId,
            boolean enforceTenantScope,
            boolean oldestFirst
    ) {
        return planListQuery(definition, filters, null, limit, offset, tenantId, enforceTenantScope, oldestFirst);
    }

    /** Lists in {@code order}, or newest first when it is null. */
    public ListQueryPlan planListQuery(
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            ListOrder order,
            int limit,
            int offset,
            String tenantId
    ) {
        return planListQuery(definition, filters, order, limit, offset, tenantId, true, false);
    }

    /** Lists in {@code order}, with or without the workspace condition. */
    public ListQueryPlan planListQuery(
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            ListOrder order,
            int limit,
            String tenantId,
            boolean enforceTenantScope
    ) {
        return planListQuery(definition, filters, order, limit, 0, tenantId, enforceTenantScope, false);
    }

    private ListQueryPlan planListQuery(
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            ListOrder order,
            int limit,
            int offset,
            String tenantId,
            boolean enforceTenantScope,
            boolean oldestFirst
    ) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        StringBuilder sql = new StringBuilder("SELECT * FROM ");
        List<Object> parameters = new ArrayList<>();
        boolean treeLink;
        try {
            TREE_LINK.remove();
            appendFromWhere(sql, parameters, definition, filters, tenantId, enforceTenantScope);
            treeLink = Boolean.TRUE.equals(TREE_LINK.get());
        } finally {
            TREE_LINK.remove();
        }
        // Under a unit (or any tree record), count up to 1,001 rows with every condition of this list, the person's own
        // limits and dates included: with few, sorting them beats walking the newest-first index through the table.
        boolean few = treeLink && !oldestFirst && sqlDialect == BaobabSqlDialect.POSTGRESQL && treeLocator != null
                && treeLocator.fewRows("SELECT 1" + sql.substring("SELECT *".length()),
                        parameters.stream().map(sqlDialect::jdbcValue).toList(), FEW_ROWS);
        if (few && order != null) {
            // A chosen order over few rows: "OFFSET 0" keeps PostgreSQL from walking that field's index through the
            // whole table to find them; it reads the few through the filters' indexes and sorts them.
            sql.insert("SELECT * FROM ".length(), "(SELECT * FROM ").append(" OFFSET 0) few");
        }
        sql.append(" ORDER BY ");
        if (order != null) {
            // Empty values last on every database, so a cursor page (ListCursor) knows where they are.
            sql.append(orderExpression(definition, order.field())).append(order.descending() ? " DESC" : " ASC")
                    .append(" NULLS LAST, ");
        }
        // With few matching rows (such as one small unit), "+ interval '0'" stops PostgreSQL walking the whole
        // newest-first index looking for them; it sorts the few instead.
        String newest = few && order == null && sqlDialect == BaobabSqlDialect.POSTGRESQL
                ? "modified_at + interval '0' DESC, created_at DESC" : "modified_at DESC, created_at DESC";
        // The id last makes the order total, so pages never swap rows that share a time (see ListCursor).
        sql.append(oldestFirst ? "created_at ASC, id ASC" : newest + ", id DESC").append(" LIMIT ? OFFSET ?");
        parameters.add(limit);
        parameters.add(offset);
        return new ListQueryPlan(sql.toString(), parameters.stream().map(sqlDialect::jdbcValue).toList());
    }

    /** Validate stored columns for a bounded summary response. */
    public List<String> validateProjection(BResourceDefinition definition, List<String> fields) {
        if (fields.isEmpty() || fields.size() > 32 || fields.stream().distinct().count() != fields.size())
            throw new BaobabValidationException("Select 1–32 distinct fields");
        var physical = definition.physicalFields().stream().map(BFieldDefinition::fieldname).collect(Collectors.toSet());
        for (String name : fields) {
            boolean system = systemField(name).isPresent() || Set.of(
                    BaobabConstants.FIELD_ID, BaobabConstants.FIELD_TENANT_ID,
                    BaobabConstants.FIELD_VERSION).contains(name);
            if (!name.matches("[a-zA-Z_][a-zA-Z0-9_]*") || !system && !physical.contains(name))
                throw new BaobabValidationException("Summary fields must be stored columns: " + name);
        }
        return List.copyOf(fields);
    }

    public ListQueryPlan planProjectedListQuery(BResourceDefinition definition, List<FilterCriterion> filters,
            ListOrder order, List<String> fields, int limit, int offset, String tenantId) {
        List<String> selected = validateProjection(definition, fields);
        var base = planListQuery(definition, filters, order, limit, offset, tenantId);
        return new ListQueryPlan("SELECT " + String.join(",", selected) + base.sql().substring("SELECT *".length()), base.parameters());
    }

    /** Counts what {@link #planListQuery} would list with the same filters, across all pages. */
    public ListQueryPlan planCountQuery(BResourceDefinition definition, List<FilterCriterion> filters, String tenantId) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ");
        List<Object> parameters = new ArrayList<>();
        appendFromWhere(sql, parameters, definition, filters, tenantId, true);
        return new ListQueryPlan(sql.toString(), parameters.stream().map(sqlDialect::jdbcValue).toList());
    }

    /**
     * Counts what {@link #planListQuery} would list, stopping at {@code cap}: the database stops reading once it has
     * found that many, so a count over millions of records costs no more than reading {@code cap} index entries.
     */
    public ListQueryPlan planCountQuery(BResourceDefinition definition, List<FilterCriterion> filters, String tenantId, int cap) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM (SELECT 1 AS one FROM ");
        List<Object> parameters = new ArrayList<>();
        appendFromWhere(sql, parameters, definition, filters, tenantId, true);
        sql.append(" LIMIT ").append(Math.max(1, cap)).append(") capped");
        return new ListQueryPlan(sql.toString(), parameters.stream().map(sqlDialect::jdbcValue).toList());
    }

    /**
     * Counts the matching records for each value of {@code field}: {@code SELECT field, COUNT(*) ... GROUP BY field},
     * at most {@code maxGroups} groups. Callers bound the groups with a filter on the field, such as an IN list.
     */
    public ListQueryPlan planGroupCountQuery(BResourceDefinition definition, List<FilterCriterion> filters, String field,
            String tenantId, int maxGroups) {
        String column = validateProjection(definition, List.of(field)).get(0);
        StringBuilder sql = new StringBuilder("SELECT " + column + " AS grp, COUNT(*) AS cnt FROM ");
        List<Object> parameters = new ArrayList<>();
        appendFromWhere(sql, parameters, definition, filters, tenantId, true);
        sql.append(" GROUP BY ").append(column).append(" LIMIT ").append(Math.max(1, maxGroups));
        return new ListQueryPlan(sql.toString(), parameters.stream().map(sqlDialect::jdbcValue).toList());
    }

    /** The ids of the matching records, to use inside another query: {@code id IN (...)}. */
    public ListQueryPlan planIdQuery(BResourceDefinition definition, List<FilterCriterion> filters, String tenantId) {
        StringBuilder sql = new StringBuilder("SELECT id FROM ");
        List<Object> parameters = new ArrayList<>();
        appendFromWhere(sql, parameters, definition, filters, tenantId, true);
        return new ListQueryPlan(sql.toString(), parameters.stream().map(sqlDialect::jdbcValue).toList());
    }

    private void appendFromWhere(
            StringBuilder sql,
            List<Object> parameters,
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            String tenantId,
            boolean enforceTenantScope) {
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(filters, "filters must not be null");
        boolean applyTenantScope = definition.tenantScoped() && tenantId != null && !tenantId.isBlank();
        if (definition.tenantScoped() && enforceTenantScope && !applyTenantScope) {
            throw new IllegalArgumentException("tenantId is required for tenant-scoped resources");
        }
        Integer recent = filters.stream().filter(filter -> filter.operator() == SqlFilterOperator.RECENT)
                .map(filter -> Math.max(1, ((Number) filter.value()).intValue())).findFirst().orElse(null);
        if (recent != null) {
            // Only the newest rows: read them first through the (tenant_id, modified_at, created_at) index, then apply
            // the other conditions to those alone, so the work is bounded however large the table is.
            sql.append("(SELECT * FROM ").append(sqlDialect.tableName(definition.tableName()))
                    .append(applyTenantScope ? " WHERE tenant_id = ?" : "")
                    .append(" ORDER BY modified_at DESC, created_at DESC LIMIT ?) recent_rows WHERE 1 = 1");
            if (applyTenantScope) parameters.add(tenantId);
            parameters.add(recent);
        } else {
            sql.append(sqlDialect.tableName(definition.tableName())).append(" WHERE 1 = 1");
            if (applyTenantScope) {
                sql.append(" AND tenant_id = ?");
                parameters.add(tenantId);
            }
        }
        for (FilterCriterion filter : filters) {
            appendFilter(sql, parameters, definition, filter, tenantId);
        }
    }

    /** A sortable expression for a field of this document: never a relation path or a child table. */
    private String orderExpression(BResourceDefinition definition, String fieldname) {
        if (fieldname.contains(".")) {
            throw new IllegalArgumentException("Cannot sort by " + fieldname);
        }
        BFieldDefinition field = resolveField(definition, fieldname);
        if (field.fieldtype() == BFieldType.TABLE) {
            throw new IllegalArgumentException("Cannot sort by the child table " + fieldname);
        }
        return field.storage() == FieldStorage.JSONB
                ? sqlDialect.jsonTextExpression(null, field.fieldname())
                : field.fieldname();
    }

    private void appendFilter(
            StringBuilder sql,
            List<Object> parameters,
            BResourceDefinition definition,
            FilterCriterion filter,
            String tenantId
    ) {
        if (filter.operator() == SqlFilterOperator.ANY_OF) {
            List<String> groups = new ArrayList<>();
            for (List<FilterCriterion> group : filter.groups()) {
                StringBuilder conditions = new StringBuilder("(1 = 1");
                group.forEach(condition -> appendFilter(conditions, parameters, definition, condition, tenantId));
                groups.add(conditions.append(")").toString());
            }
            sql.append(" AND (").append(groups.isEmpty() ? "1 = 0" : String.join(" OR ", groups)).append(")");
            return;
        }
        if (filter.operator() == SqlFilterOperator.IN_RECORDS) {
            appendRecordSelection(sql, parameters, definition, filter, tenantId);
            return;
        }
        if (filter.operator() == SqlFilterOperator.RECENT) {
            return;   // applied to the FROM in appendFromWhere
        }
        if (filter.operator() == SqlFilterOperator.DESCENDANT_OF || filter.operator() == SqlFilterOperator.DESCENDANT_OF_OR_SELF) {
            appendTreeFilter(sql, parameters, definition, filter, tenantId);
            return;
        }
        if (filter.field().contains(".")) {
            appendRelationFilter(sql, parameters, definition, filter, tenantId);
            return;
        }

        BFieldDefinition field = resolveField(definition, filter.field());
        String expression = field.storage() == FieldStorage.JSONB
                ? sqlDialect.jsonTextExpression(null, field.fieldname())
                : field.fieldname();
        sql.append(" AND ").append(filter.operator().predicate(expression,
                FilterValues.toBind(field, filter, resourceRegistry), parameters));
    }

    /**
     * Records under one record, by the indexed path every one of them starts with; none when that record is not found.
     * On a tree type's own name or parent field it reads the type's own paths. On a Link to another tree type, such as a
     * Loan's branch, it keeps records whose linked record sits under that one: one subquery on the target's path index.
     */
    private void appendTreeFilter(StringBuilder sql, List<Object> parameters, BResourceDefinition definition,
            FilterCriterion filter, String tenantId) {
        BFieldDefinition link = definition.fields().stream().filter(field -> field.fieldname().equals(filter.field())).findFirst().orElse(null);
        boolean ownTree = definition.isTree() && (BaobabConstants.FIELD_NAME.equals(filter.field())
                || definition.tree().parentField().equals(filter.field()));
        if (!ownTree && link != null && link.fieldtype() == BFieldType.LINK && link.storage() != FieldStorage.JSONB) {
            BResourceDefinition target = resourceRegistry != null ? resourceRegistry.find(link.options()).orElse(null)
                    : Baobab.meta().find(link.options()).orElse(null);
            if (target == null || !target.isTree()) {
                throw new IllegalArgumentException(link.label() + " does not link to a tree, so it has no \"descendant of\".");
            }
            appendLinkedTreeFilter(sql, parameters, definition, link, target, filter, tenantId);
            return;
        }
        if (!definition.isTree()) {
            throw new IllegalArgumentException(definition.resourceLabel() + " is not a tree, so it has no \"descendant of\".");
        }
        if (treeLocator == null) {
            throw new IllegalStateException("Tree filters need the framework's tree service");
        }
        Optional<? extends TreeLocator.Place> place = treeLocator.locate(definition, tenantId, String.valueOf(filter.value()));
        if (place.isEmpty()) {
            sql.append(" AND 1 = 0");
            return;
        }
        // Written into the SQL rather than bound, so PostgreSQL uses the path index for every plan, generic ones too.
        // A path holds only ids and slashes, which the check below guarantees.
        sql.append(" AND (").append(BTreeSettings.PATH_COLUMN).append(" LIKE '")
                .append(pathLiteral(place.get().below())).append("%'");
        if (filter.operator() == SqlFilterOperator.DESCENDANT_OF_OR_SELF) {
            sql.append(" OR id = ?");
            parameters.add(place.get().id());
        }
        sql.append(")");
    }

    private void appendLinkedTreeFilter(StringBuilder sql, List<Object> parameters, BResourceDefinition definition, BFieldDefinition link,
            BResourceDefinition target, FilterCriterion filter, String tenantId) {
        if (treeLocator == null) {
            throw new IllegalStateException("Tree filters need the framework's tree service");
        }
        String targetTenant = target.tenantScoped() ? tenantId : null;
        Optional<? extends TreeLocator.Place> place = treeLocator.locate(target, targetTenant, String.valueOf(filter.value()));
        if (place.isEmpty()) {
            sql.append(" AND 1 = 0");
            return;
        }
        // On PostgreSQL, a subtree of at most a few thousand records is bound as ids: the planner then sees how few
        // they are, and with few matching rows the list sorts them instead of reading the whole table in order.
        if (sqlDialect == BaobabSqlDialect.POSTGRESQL) {
            Optional<List<UUID>> under = treeLocator.idsUnder(target, targetTenant, place.get(), MAX_BOUND_TREE_IDS);
            if (under.isPresent()) {
                List<UUID> ids = new ArrayList<>(under.get());
                if (filter.operator() == SqlFilterOperator.DESCENDANT_OF_OR_SELF) ids.add(place.get().id());
                if (ids.isEmpty()) {
                    sql.append(" AND 1 = 0");
                    return;
                }
                // One parameter however many units: a stable statement, and the planner still sees the ids.
                sql.append(" AND ").append(link.fieldname()).append(" = ANY (CAST(? AS uuid[]))");
                parameters.add(ids.stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}")));
                TREE_LINK.set(true);
                return;
            }
        }
        TREE_LINK.set(true);
        sql.append(" AND (").append(link.fieldname()).append(" IN (SELECT id FROM ").append(sqlDialect.tableName(target.tableName()))
                .append(" WHERE ").append(BTreeSettings.PATH_COLUMN).append(" LIKE '")
                .append(pathLiteral(place.get().below())).append("%'");
        if (target.tenantScoped() && targetTenant != null) {
            sql.append(" AND tenant_id = ?");
            parameters.add(targetTenant);
        }
        sql.append(")");
        if (filter.operator() == SqlFilterOperator.DESCENDANT_OF_OR_SELF) {
            sql.append(" OR ").append(link.fieldname()).append(" = ?");
            parameters.add(place.get().id());
        }
        sql.append(")");
    }

    private static final Pattern PATH = Pattern.compile("[0-9a-fA-F/-]+");

    /** A tree path, safe to write into SQL: ids and slashes only. */
    public static String pathLiteral(String path) {
        if (path == null || !PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("Not a tree path");
        }
        return path;
    }

    private void appendRecordSelection(StringBuilder sql, List<Object> parameters, BResourceDefinition definition,
            FilterCriterion filter, String tenantId) {
        RecordSelection selection = (RecordSelection) filter.value();
        BResourceDefinition source = resourceRegistry != null ? resourceRegistry.getRequired(selection.documentType())
                : Baobab.meta().getRequired(selection.documentType());
        BFieldDefinition selected = resolveField(source, selection.field());
        // Record ids kept in a text column are compared as ids, so the primary key index still serves.
        boolean id = BaobabConstants.FIELD_ID.equals(filter.field());
        String left = id ? filter.field() : resolveField(definition, filter.field()).fieldname();
        String right = id && selected.fieldtype() != BFieldType.LINK
                ? "CAST(" + selected.fieldname() + " AS UUID)" : selected.fieldname();
        sql.append(" AND ").append(left).append(" IN (SELECT ").append(right).append(" FROM ");
        appendFromWhere(sql, parameters, source, selection.filters(), tenantId, true);
        sql.append(")");
    }

    private void appendRelationFilter(
            StringBuilder sql,
            List<Object> parameters,
            BResourceDefinition definition,
            FilterCriterion filter,
            String tenantId) {
        String[] path = filter.field().split("\\.", 2);
        if (path.length != 2) {
            throw new IllegalArgumentException("Invalid relation filter: " + filter.field());
        }

        BFieldDefinition relationField = definition.getRequiredField(path[0]);
        BResourceDefinition relatedDefinition = resolveRelatedDefinition(relationField);
        BFieldDefinition relatedField = resolveField(relatedDefinition, path[1]);

        if (relationField.fieldtype() == BFieldType.LINK) {
            sql.append(" AND EXISTS (SELECT 1 FROM ")
                    .append(sqlDialect.tableName(relatedDefinition.tableName()))
                    .append(" rel WHERE rel.id = ")
                    .append(sqlDialect.tableName(definition.tableName()))
                    .append(".")
                    .append(relationField.fieldname());
            appendTenantScope(sql, parameters, relatedDefinition, tenantId, "rel");
            appendRelatedFieldPredicate(sql, parameters, relatedField, filter, "rel");
            sql.append(")");
            return;
        }

        if (relationField.fieldtype() == BFieldType.TABLE) {
            sql.append(" AND EXISTS (SELECT 1 FROM ")
                    .append(sqlDialect.tableName(relatedDefinition.tableName()))
                    .append(" child WHERE child.parent_id = ")
                    .append(sqlDialect.tableName(definition.tableName()))
                    .append(".id AND child.parentfield = ?");
            parameters.add(relationField.fieldname());
            if (relatedDefinition.tenantScoped()) {
                if (tenantId == null || tenantId.isBlank()) {
                    throw new IllegalArgumentException(
                            "tenantId is required for tenant-scoped child relation filters");
                }
                sql.append(" AND child.tenant_id = ?");
                parameters.add(tenantId);
            }
            appendRelatedFieldPredicate(sql, parameters, relatedField, filter, "child");
            sql.append(")");
            return;
        }

        throw new IllegalArgumentException("Field " + relationField.fieldname() + " is not a relation");
    }

    private void appendTenantScope(
            StringBuilder sql,
            List<Object> parameters,
            BResourceDefinition definition,
            String tenantId,
            String alias) {
        if (definition.tenantScoped()) {
            if (tenantId == null || tenantId.isBlank()) {
                throw new IllegalArgumentException("tenantId is required for tenant-scoped relation filters");
            }
            sql.append(" AND ").append(alias).append(".tenant_id = ?");
            parameters.add(tenantId);
        }
    }

    private void appendRelatedFieldPredicate(
            StringBuilder sql,
            List<Object> parameters,
            BFieldDefinition relatedField,
            FilterCriterion filter,
            String alias) {
        String expression = relatedField.storage() == FieldStorage.JSONB
                ? sqlDialect.jsonTextExpression(alias, relatedField.fieldname())
                : alias + "." + relatedField.fieldname();
        sql.append(" AND ").append(filter.operator().predicate(expression,
                FilterValues.toBind(relatedField, filter, resourceRegistry), parameters));
    }

    private BFieldDefinition resolveField(BResourceDefinition definition, String fieldname) {
        return systemField(fieldname).orElseGet(() -> definition.getRequiredField(fieldname));
    }

    private static final Map<String, BFieldType> SYSTEM_COLUMNS = Map.of(
            "id", BFieldType.LINK,
            "name", BFieldType.DATA,
            "owner", BFieldType.DATA,
            "created_by", BFieldType.DATA,
            "modified_by", BFieldType.DATA,
            "created_at", BFieldType.DATETIME,
            "modified_at", BFieldType.DATETIME,
            "docstatus", BFieldType.INT);

    /** A column every document table has (name, owner, created_at and so on), as a field; empty for any other name. */
    public static Optional<BFieldDefinition> systemFieldOf(String fieldname) {
        return systemField(fieldname);
    }

    /** Columns every document table has, so filters can use them without metadata fields. */
    static Optional<BFieldDefinition> systemField(String fieldname) {
        BFieldType type = SYSTEM_COLUMNS.get(fieldname);
        return type == null
                ? Optional.empty()
                : Optional.of(new BFieldDefinition("system-" + fieldname, fieldname, fieldname, type,
                        FieldStorage.SYSTEM, true, null, true, true));
    }

    private BResourceDefinition resolveRelatedDefinition(BFieldDefinition field) {
        if (field.options() == null || field.options().isBlank()) {
            throw new IllegalArgumentException("Field " + field.fieldname() + " does not declare a related resource");
        }
        if (resourceRegistry != null) {
            return resourceRegistry.getRequired(field.options());
        }
        try {
            return Baobab.meta().getRequired(field.options());
        } catch (IllegalStateException exception) {
            throw new IllegalArgumentException(
                    "Relation filter requires a resource registry for " + field.options(), exception);
        }
    }
}
