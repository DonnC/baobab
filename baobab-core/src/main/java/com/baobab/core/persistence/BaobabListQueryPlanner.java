package com.baobab.core.persistence;

import com.baobab.core.Baobab;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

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
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(filters, "filters must not be null");
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        boolean applyTenantScope = definition.tenantScoped() && tenantId != null && !tenantId.isBlank();
        if (definition.tenantScoped() && enforceTenantScope && !applyTenantScope) {
            throw new IllegalArgumentException("tenantId is required for tenant-scoped resources");
        }

        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE 1 = 1");
        List<Object> parameters = new ArrayList<>();

        if (applyTenantScope) {
            sql.append(" AND tenant_id = ?");
            parameters.add(tenantId);
        }

        for (FilterCriterion filter : filters) {
            appendFilter(sql, parameters, definition, filter, tenantId);
        }

        sql.append(" ORDER BY created_at DESC LIMIT ? OFFSET ?");
        parameters.add(limit);
        parameters.add(offset);
        return new ListQueryPlan(sql.toString(), List.copyOf(parameters));
    }

    private void appendFilter(
            StringBuilder sql,
            List<Object> parameters,
            BResourceDefinition definition,
            FilterCriterion filter,
            String tenantId
    ) {
        if (filter.field().contains(".")) {
            appendRelationFilter(sql, parameters, definition, filter, tenantId);
            return;
        }

        BFieldDefinition field = resolveField(definition, filter.field());
        if (field.storage() == FieldStorage.JSONB) {
            sql.append(" AND ")
                    .append(sqlDialect.jsonTextExpression(null, field.fieldname()))
                    .append(" ")
                    .append(filter.operator().sqlSymbol())
                    .append(" ?");
        } else {
            sql.append(" AND ")
                    .append(field.fieldname())
                    .append(" ")
                    .append(filter.operator().sqlSymbol())
                    .append(" ?");
        }
        parameters.add(filter.value());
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
        if (relatedField.storage() == FieldStorage.JSONB) {
            sql.append(" AND ")
                    .append(sqlDialect.jsonTextExpression(alias, relatedField.fieldname()))
                    .append(" ")
                    .append(filter.operator().sqlSymbol())
                    .append(" ?");
        } else {
            sql.append(" AND ")
                    .append(alias)
                    .append(".")
                    .append(relatedField.fieldname())
                    .append(" ")
                    .append(filter.operator().sqlSymbol())
                    .append(" ?");
        }
        parameters.add(filter.value());
    }

    private BFieldDefinition resolveField(BResourceDefinition definition, String fieldname) {
        if ("name".equals(fieldname)) {
            return new BFieldDefinition("system-name", "name", "Name", BFieldType.DATA, FieldStorage.SYSTEM, true,
                    null, true, true);
        }
        return definition.getRequiredField(fieldname);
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
