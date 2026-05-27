package com.baobab.core.persistence;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds the safe, metadata-aware list query skeleton for tenant-scoped resources.
 */
public class BaobabListQueryPlanner {

    public ListQueryPlan planListQuery(
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            int limit,
            int offset,
            String tenantId
    ) {
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(filters, "filters must not be null");
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        if (definition.tenantScoped() && (tenantId == null || tenantId.isBlank())) {
            throw new IllegalArgumentException("tenantId is required for tenant-scoped resources");
        }

        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(definition.tableName())
                .append(" WHERE 1 = 1");
        List<Object> parameters = new ArrayList<>();

        if (definition.tenantScoped()) {
            sql.append(" AND tenant_id = ?");
            parameters.add(tenantId);
        }

        for (FilterCriterion filter : filters) {
            BFieldDefinition field = definition.getRequiredField(filter.field());
            appendFilter(sql, parameters, field, filter);
        }

        sql.append(" ORDER BY modified_at DESC LIMIT ? OFFSET ?");
        parameters.add(limit);
        parameters.add(offset);
        return new ListQueryPlan(sql.toString(), List.copyOf(parameters));
    }

    private void appendFilter(
            StringBuilder sql,
            List<Object> parameters,
            BFieldDefinition field,
            FilterCriterion filter
    ) {
        if (field.storage() == FieldStorage.JSONB) {
            sql.append(" AND additional_data ->> '")
                    .append(field.fieldname())
                    .append("' ")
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
}

