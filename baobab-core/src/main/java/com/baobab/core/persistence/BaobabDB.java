package com.baobab.core.persistence;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Metadata-aware persistence gateway for Baobab.
 *
 * <p>This early implementation focuses on explicit planning rather than direct
 * JDBC execution. It prepares insert and list statements from the resource
 * definition, keeps tenant-sensitive fields first-class, and separates physical
 * columns from JSONB-backed payload data. The design leaves room for a later
 * JdbcTemplate-backed execution layer without losing testability.</p>
 */
@RequiredArgsConstructor
public class BaobabDB {

    private final ObjectMapper objectMapper;
    private final BaobabListQueryPlanner listQueryPlanner;

    /**
     * Builds a metadata-aware insert statement for the provided resource.
     *
     * @param definition resource metadata
     * @param resource logical document to persist
     * @return prepared insert statement
     */
    public PreparedInsertStatement prepareInsert(BResourceDefinition definition, BaseBResource resource) {
        List<String> columns = new ArrayList<>(List.of(
                "id",
                "name",
                "tenant_id",
                "owner",
                "created_at",
                "modified_at",
                "docstatus"
        ));
        List<Object> parameters = new ArrayList<>(List.of(
                resource.getId(),
                resource.getName(),
                resource.getTenantId(),
                resource.getOwner(),
                resource.getCreatedAt(),
                resource.getModifiedAt(),
                resource.getDocstatus()
        ));

        Map<String, Object> jsonbPayload = new LinkedHashMap<>(resource.getAdditionalData());
        for (BFieldDefinition field : definition.fields()) {
            if (field.storage() == FieldStorage.PHYSICAL || field.storage() == FieldStorage.SYSTEM) {
                columns.add(field.fieldname());
                parameters.add(resource.getAdditionalData().get(field.fieldname()));
                jsonbPayload.remove(field.fieldname());
            }
        }

        columns.add("additional_data");
        parameters.add(writeJson(jsonbPayload));

        String sql = "INSERT INTO " + definition.tableName() +
                " (" + String.join(", ", columns) + ") VALUES (" + placeholders(columns.size()) + ")";
        return new PreparedInsertStatement(sql, List.copyOf(parameters));
    }

    /**
     * Delegates list query planning to the metadata-aware query planner.
     *
     * @param definition resource metadata
     * @param filters requested filters
     * @param limit page size
     * @param offset page offset
     * @param tenantId active tenant identity
     * @return prepared list query plan
     */
    public ListQueryPlan planList(BResourceDefinition definition, List<FilterCriterion> filters, int limit, int offset, String tenantId) {
        return listQueryPlanner.planListQuery(definition, filters, limit, offset, tenantId);
    }

    private String writeJson(Map<String, Object> jsonbPayload) {
        try {
            return objectMapper.writeValueAsString(jsonbPayload);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to serialize additional_data payload", exception);
        }
    }

    private String placeholders(int count) {
        return String.join(", ", java.util.Collections.nCopies(count, "?"));
    }
}
