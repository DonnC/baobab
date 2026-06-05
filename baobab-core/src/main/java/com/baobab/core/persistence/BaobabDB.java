package com.baobab.core.persistence;

import com.baobab.core.document.BaseDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.security.TenantContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.postgresql.util.PGobject;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Clob;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Superpowered persistence gateway for Baobab's metadata-driven document model.
 */
@RequiredArgsConstructor
public class BaobabDB {

    private static final Pattern READ_ONLY_SQL = Pattern.compile("(?is)^\\s*(select|with)\\b");

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final BaobabListQueryPlanner listQueryPlanner;

    public BaobabDB(ObjectMapper objectMapper, BaobabListQueryPlanner listQueryPlanner) {
        this(null, objectMapper, listQueryPlanner);
    }

    public PreparedInsertStatement prepareInsert(BResourceDefinition definition, BaseDocument resource) {
        List<String> columns = new ArrayList<>(List.of(
                "id", "name", "tenant_id", "owner", "created_at", "modified_at", "docstatus"));
        List<Object> parameters = new ArrayList<>(List.of(
                resource.getId(), resource.getName(), resource.getTenantId(), resource.getOwner(),
                resource.getCreatedAt(), resource.getModifiedAt(), resource.getDocstatus()));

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
        return new PreparedInsertStatement(sql, Collections.unmodifiableList(new ArrayList<>(parameters)));
    }

    public BaseDocument save(BResourceDefinition definition, BaseDocument resource) {
        requireJdbcTemplate();
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(resource, "resource must not be null");

        enforceTenantConsistency(definition, resource);
        resource.syncDataFromTypedFields();
        if (exists(definition, resource.getName())) {
            executeUpdate(definition, resource);
        } else {
            executeInsert(definition, resource);
        }
        return getDocument(definition, resource.getName())
                .orElseThrow(() -> new IllegalStateException("Document disappeared immediately after save"));
    }

    public Optional<BaseDocument> getDocument(BResourceDefinition definition, String name) {
        requireJdbcTemplate();
        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(definition.tableName())
                .append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(name));
        appendTenantPredicate(definition, sql, parameters);

        List<BaseDocument> results = jdbcTemplate.query(
                sql.toString(),
                (resultSet, rowNum) -> mapRow(resultSet, rowNum, definition),
                parameters.toArray());
        return results.stream().findFirst();
    }

    public List<BaseDocument> getList(BResourceDefinition definition, List<FilterCriterion> filters, int limit,
            int offset) {
        requireJdbcTemplate();
        ListQueryPlan plan = planList(definition, filters, limit, offset, currentTenantId(definition));
        return jdbcTemplate.query(
                plan.sql(),
                (resultSet, rowNum) -> mapRow(resultSet, rowNum, definition),
                plan.parameters().toArray());
    }

    public boolean exists(BResourceDefinition definition, String name) {
        return count(definition, List.of(new FilterCriterion("name", SqlFilterOperator.EQ, name))) > 0;
    }

    public long count(BResourceDefinition definition, List<FilterCriterion> filters) {
        requireJdbcTemplate();
        QueryParts queryParts = buildFilterQuery(definition, filters, currentTenantId(definition));
        String sql = "SELECT COUNT(*) FROM " + definition.tableName() + queryParts.whereClause();
        Long result = jdbcTemplate.queryForObject(sql, Long.class, queryParts.parameters().toArray());
        return result == null ? 0 : result;
    }

    public void delete(BResourceDefinition definition, String name) {
        requireJdbcTemplate();
        StringBuilder sql = new StringBuilder("DELETE FROM ")
                .append(definition.tableName())
                .append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(name));
        appendTenantPredicate(definition, sql, parameters);
        jdbcTemplate.update(sql.toString(), parameters.toArray());
    }

    public ListQueryPlan planList(BResourceDefinition definition, List<FilterCriterion> filters, int limit, int offset,
            String tenantId) {
        return listQueryPlanner.planListQuery(definition, filters, limit, offset, tenantId);
    }

    private void executeInsert(BResourceDefinition definition, BaseDocument resource) {
        PreparedInsertStatement statement = prepareInsert(definition, resource);
        jdbcTemplate.update(statement.sql(), statement.parameters().toArray());
    }

    private void executeUpdate(BResourceDefinition definition, BaseDocument resource) {
        List<String> assignments = new ArrayList<>(List.of(
                "owner = ?", "modified_at = ?", "docstatus = ?"));
        List<Object> parameters = new ArrayList<>(List.of(
                resource.getOwner(), resource.getModifiedAt(), resource.getDocstatus()));

        Map<String, Object> jsonbPayload = new LinkedHashMap<>(resource.getAdditionalData());
        for (BFieldDefinition field : definition.fields()) {
            if (field.storage() == FieldStorage.PHYSICAL || field.storage() == FieldStorage.SYSTEM) {
                assignments.add(field.fieldname() + " = ?");
                parameters.add(resource.getAdditionalData().get(field.fieldname()));
                jsonbPayload.remove(field.fieldname());
            }
        }
        assignments.add("additional_data = ?");
        parameters.add(writeJson(jsonbPayload));
        parameters.add(resource.getName());

        StringBuilder sql = new StringBuilder("UPDATE ")
                .append(definition.tableName())
                .append(" SET ")
                .append(String.join(", ", assignments))
                .append(" WHERE name = ?");

        if (definition.tenantScoped()) {
            sql.append(" AND tenant_id = ?");
            parameters.add(TenantContext.requireTenantId());
        }
        jdbcTemplate.update(sql.toString(), parameters.toArray());
    }

    private BaseDocument mapRow(ResultSet resultSet, int rowNum, BResourceDefinition definition) throws SQLException {
        BaseDocument resource = new GenericDocument();
        resource.setId(readUuid(resultSet.getObject("id")));
        resource.setName(resultSet.getString("name"));
        resource.setTenantId(resultSet.getString("tenant_id"));
        resource.setOwner(resultSet.getString("owner"));
        resource.setCreatedAt(readInstant(resultSet.getObject("created_at")));
        resource.setModifiedAt(readInstant(resultSet.getObject("modified_at")));
        resource.setDocstatus((Integer) resultSet.getObject("docstatus"));

        Map<String, Object> additionalData = new LinkedHashMap<>();
        for (BFieldDefinition field : definition.fields()) {
            if (field.storage() == FieldStorage.PHYSICAL || field.storage() == FieldStorage.SYSTEM) {
                additionalData.put(field.fieldname(), resultSet.getObject(field.fieldname()));
            }
        }
        additionalData.putAll(readAdditionalData(resultSet.getObject("additional_data")));
        resource.setAdditionalData(additionalData);
        resource.syncTypedFieldsFromData();
        return resource;
    }

    private void appendTenantPredicate(BResourceDefinition definition, StringBuilder sql, List<Object> parameters) {
        if (definition.tenantScoped()) {
            sql.append(" AND tenant_id = ?");
            parameters.add(TenantContext.requireTenantId());
        }
    }

    private void enforceTenantConsistency(BResourceDefinition definition, BaseDocument resource) {
        if (!definition.tenantScoped())
            return;
        String tenantId = TenantContext.requireTenantId();
        if (resource.getTenantId() == null) {
            resource.setTenantId(tenantId);
            return;
        }
        if (!tenantId.equals(resource.getTenantId())) {
            throw new IllegalArgumentException("Resource tenantId does not match the active tenant context");
        }
    }

    private String currentTenantId(BResourceDefinition definition) {
        return definition.tenantScoped() ? TenantContext.requireTenantId() : null;
    }

    private UUID readUuid(Object value) {
        if (value instanceof UUID uuid)
            return uuid;
        return value == null ? null : UUID.fromString(value.toString());
    }

    private Instant readInstant(Object value) {
        if (value instanceof Instant instant)
            return instant;
        if (value instanceof OffsetDateTime odt)
            return odt.toInstant();
        if (value instanceof java.sql.Timestamp ts)
            return ts.toInstant();
        return value == null ? null : Instant.parse(value.toString());
    }

    private Map<String, Object> readAdditionalData(Object value) {
        if (value == null)
            return Collections.emptyMap();
        String json;
        if (value instanceof PGobject pg)
            json = pg.getValue();
        else if (value instanceof Clob clob) {
            try {
                json = clob.getSubString(1, (int) clob.length());
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        } else
            json = value.toString();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String writeJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    private void requireJdbcTemplate() {
        if (jdbcTemplate == null)
            throw new IllegalStateException("Missing JDBC support");
    }

    public List<Map<String, Object>> sql(
            BResourceDefinition definition,
            String sql,
            List<?> parameters,
            RawSqlMode mode) {
        requireJdbcTemplate();
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(sql, "sql must not be null");
        Objects.requireNonNull(parameters, "parameters must not be null");
        Objects.requireNonNull(mode, "mode must not be null");

        if (!READ_ONLY_SQL.matcher(sql).find()) {
            throw new IllegalArgumentException("BaobabDB.sql only allows read-only SELECT or WITH statements");
        }

        List<Object> effectiveParameters = new ArrayList<>(parameters);
        String effectiveSql = sql;

        if (definition.tenantScoped() && mode == RawSqlMode.TENANT_SCOPED) {
            if (!sql.toLowerCase(java.util.Locale.ROOT).contains("tenant_id")) {
                throw new IllegalArgumentException(
                        "Tenant-scoped raw SQL must project tenant_id so it can be wrapped safely");
            }
            effectiveSql = "SELECT * FROM (" + sql + ") AS baobab_raw WHERE tenant_id = ?";
            effectiveParameters.add(TenantContext.requireTenantId());
        }

        return jdbcTemplate.queryForList(effectiveSql, effectiveParameters.toArray());
    }

    private record QueryParts(String whereClause, List<Object> parameters) {
    }

    private BFieldDefinition resolveField(BResourceDefinition definition, String fieldname) {
        if ("name".equals(fieldname)) {
            return new BFieldDefinition("system-name", "name", "Name", com.baobab.core.metadata.BFieldType.DATA,
                    FieldStorage.SYSTEM, true, null, true, true);
        }
        return definition.getRequiredField(fieldname);
    }

    private QueryParts buildFilterQuery(BResourceDefinition definition, List<FilterCriterion> filters,
            String tenantId) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> parameters = new ArrayList<>();
        if (definition.tenantScoped()) {
            where.append(" AND tenant_id = ?");
            parameters.add(tenantId);
        }
        for (FilterCriterion filter : filters) {
            BFieldDefinition field = resolveField(definition, filter.field());
            if (field.storage() == FieldStorage.JSONB) {
                where.append(" AND additional_data ->> '").append(field.fieldname()).append("' ")
                        .append(filter.operator().sqlSymbol()).append(" ?");
            } else {
                where.append(" AND ").append(field.fieldname()).append(" ").append(filter.operator().sqlSymbol())
                        .append(" ?");
            }
            parameters.add(filter.value());
        }
        return new QueryParts(where.toString(), Collections.unmodifiableList(new ArrayList<>(parameters)));
    }
}
