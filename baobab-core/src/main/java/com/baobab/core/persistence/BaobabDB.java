package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BFieldType;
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

    public PreparedInsertStatement prepareInsert(BResourceDefinition definition, BaobabDocument resource) {
        List<String> columns = new ArrayList<>(List.of(
                "id", "name", "tenant_id", "owner", "created_at", "modified_at", "docstatus"));
        List<Object> parameters = new ArrayList<>(List.of(
                resource.getId(), resource.getName(), resource.getTenantId(), resource.getOwner(),
                resource.getCreatedAt(), resource.getModifiedAt(), resource.getDocstatus()));

        Map<String, Object> jsonbPayload = new LinkedHashMap<>(resource.getAdditionalData());

        // System relation fields
        String[] sysFields = { "parent", "parenttype", "parentfield", "idx" };
        for (String sf : sysFields) {
            if (jsonbPayload.containsKey(sf)) {
                columns.add(sf);
                parameters.add(jsonbPayload.remove(sf));
            }
        }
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

    public BaobabDocument save(BResourceDefinition definition, BaobabDocument resource) {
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

        executeDeltaEngine(definition, resource);

        return getDocument(definition, resource.getName())
                .orElseThrow(() -> new IllegalStateException("Document disappeared immediately after save"));
    }

    public <T extends BaobabDocument> T get(Class<T> type, String id, Fetch... fetches) {
        requireJdbcTemplate();
        String resourceName = type.getSimpleName();
        BResourceDefinition definition = com.baobab.core.Baobab.meta().getRequired(resourceName);

        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(definition.tableName())
                .append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(id));
        appendTenantPredicate(definition, sql, parameters);

        BaobabRowMapper<T> mapper = new BaobabRowMapper<>(type, objectMapper);
        List<T> results = jdbcTemplate.query(sql.toString(), mapper, parameters.toArray());

        if (results.isEmpty())
            return null;
        T doc = results.get(0);

        hydrateFetches(doc, definition, type.getPackageName(), fetches);
        return doc;
    }

    public <T extends BaobabDocument> List<T> getList(Class<T> type, Map<String, Object> filters, Fetch... fetches) {
        requireJdbcTemplate();
        String resourceName = type.getSimpleName();
        BResourceDefinition definition = com.baobab.core.Baobab.meta().getRequired(resourceName);

        List<FilterCriterion> queryFilters = new ArrayList<>();
        if (filters != null) {
            filters.forEach((k, v) -> queryFilters.add(new FilterCriterion(k, SqlFilterOperator.EQ, v)));
        }

        ListQueryPlan plan = planList(definition, queryFilters, 1000, 0, currentTenantId(definition));
        BaobabRowMapper<T> mapper = new BaobabRowMapper<>(type, objectMapper);
        List<T> results = jdbcTemplate.query(plan.sql(), mapper, plan.parameters().toArray());

        for (T doc : results) {
            hydrateFetches(doc, definition, type.getPackageName(), fetches);
        }
        return results;
    }

    @SuppressWarnings("unchecked")
    private <T extends BaobabDocument> void hydrateFetches(T doc, BResourceDefinition definition, String pkg,
            Fetch... fetches) {
        if (fetches == null || fetches.length == 0)
            return;

        for (Fetch fetch : fetches) {
            BFieldDefinition fieldDef = resolveField(definition, fetch.field());
            if (fetch.isTable()) {
                String childResourceType = fieldDef.options();
                if (childResourceType == null)
                    continue;
                BResourceDefinition childDef = com.baobab.core.Baobab.meta().getRequired(childResourceType);
                String childSql = "SELECT * FROM " + childDef.tableName()
                        + " WHERE parent = ? AND parenttype = ? ORDER BY idx ASC";

                try {
                    Class<BaobabDocument> childClass = (Class<BaobabDocument>) Class
                            .forName(pkg + "." + childResourceType);
                    BaobabRowMapper<BaobabDocument> childMapper = new BaobabRowMapper<>(childClass, objectMapper);
                    List<BaobabDocument> children = jdbcTemplate.query(childSql, childMapper, doc.getName(),
                            definition.resourceName());

                    org.springframework.beans.BeanWrapper wrapper = org.springframework.beans.PropertyAccessorFactory
                            .forBeanPropertyAccess(doc);
                    if (wrapper.isWritableProperty(fetch.field())) {
                        wrapper.setPropertyValue(fetch.field(), children);
                    } else {
                        doc.getAdditionalData().put(fetch.field(), children);
                    }
                } catch (Exception e) {
                    throw new IllegalStateException("Failed to hydrate table field " + fetch.field(), e);
                }
            } else {
                String linkId = (String) doc.getAdditionalData().get(fetch.field());
                if (linkId == null) {
                    org.springframework.beans.BeanWrapper wrapper = org.springframework.beans.PropertyAccessorFactory
                            .forBeanPropertyAccess(doc);
                    if (wrapper.isReadableProperty(fetch.field())) {
                        Object val = wrapper.getPropertyValue(fetch.field());
                        if (val != null)
                            linkId = val.toString();
                    }
                }

                if (linkId != null && fieldDef.options() != null) {
                    try {
                        String linkedResourceType = fieldDef.options();
                        Class<BaobabDocument> linkedClass = (Class<BaobabDocument>) Class
                                .forName(pkg + "." + linkedResourceType);
                        BaobabDocument linkedDoc = get(linkedClass, linkId);

                        org.springframework.beans.BeanWrapper wrapper = org.springframework.beans.PropertyAccessorFactory
                                .forBeanPropertyAccess(doc);
                        String docProp = fetch.field() + "Doc";
                        if (wrapper.isWritableProperty(docProp)) {
                            wrapper.setPropertyValue(docProp, linkedDoc);
                        } else {
                            doc.getAdditionalData().put(docProp, linkedDoc);
                        }
                    } catch (Exception e) {
                        throw new IllegalStateException("Failed to hydrate link field " + fetch.field(), e);
                    }
                }
            }
        }
    }

    public Optional<BaobabDocument> getDocument(BResourceDefinition definition, String name) {
        requireJdbcTemplate();
        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(definition.tableName())
                .append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(name));
        appendTenantPredicate(definition, sql, parameters);

        List<BaobabDocument> results = jdbcTemplate.query(
                sql.toString(),
                (resultSet, rowNum) -> mapRow(resultSet, rowNum, definition),
                parameters.toArray());
        return results.stream().findFirst();
    }

    public List<? extends BaobabDocument> getList(BResourceDefinition definition, List<FilterCriterion> filters,
            int limit,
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

    private void executeInsert(BResourceDefinition definition, BaobabDocument resource) {
        PreparedInsertStatement statement = prepareInsert(definition, resource);
        jdbcTemplate.update(statement.sql(), statement.parameters().toArray());
    }

    private void executeUpdate(BResourceDefinition definition, BaobabDocument resource) {
        List<String> assignments = new ArrayList<>(List.of(
                "owner = ?", "modified_at = ?", "docstatus = ?"));
        List<Object> parameters = new ArrayList<>(List.of(
                resource.getOwner(), resource.getModifiedAt(), resource.getDocstatus()));

        Map<String, Object> jsonbPayload = new LinkedHashMap<>(resource.getAdditionalData());

        String[] sysFields = { "parent", "parenttype", "parentfield", "idx" };
        for (String sf : sysFields) {
            if (jsonbPayload.containsKey(sf)) {
                assignments.add(sf + " = ?");
                parameters.add(jsonbPayload.remove(sf));
            }
        }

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

    @SuppressWarnings("unchecked")
    private void executeDeltaEngine(BResourceDefinition definition, BaobabDocument resource) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldtype() == BFieldType.TABLE) {
                String childResourceType = field.options();
                if (childResourceType == null)
                    continue;
                BResourceDefinition childDef = com.baobab.core.Baobab.meta().getRequired(childResourceType);

                org.springframework.beans.BeanWrapper wrapper = org.springframework.beans.PropertyAccessorFactory
                        .forBeanPropertyAccess(resource);
                List<BaobabDocument> incomingChildren = null;
                if (wrapper.isReadableProperty(field.fieldname())) {
                    incomingChildren = (List<BaobabDocument>) wrapper.getPropertyValue(field.fieldname());
                } else {
                    incomingChildren = (List<BaobabDocument>) resource.getAdditionalData().get(field.fieldname());
                }
                if (incomingChildren != null) {
                    String idSql = "SELECT name FROM " + childDef.tableName() + " WHERE parent = ? AND parenttype = ?";
                    List<String> existingNames = jdbcTemplate.queryForList(idSql, String.class, resource.getName(),
                            definition.resourceName());

                    List<BaobabDocument> toInsert = new ArrayList<>();
                    List<BaobabDocument> toUpdate = new ArrayList<>();
                    List<String> toDelete = new ArrayList<>(existingNames);

                    for (int i = 0; i < incomingChildren.size(); i++) {
                        BaobabDocument child = incomingChildren.get(i);
                        child.getAdditionalData().put("parent", resource.getName());
                        child.getAdditionalData().put("parenttype", definition.resourceName());
                        child.getAdditionalData().put("parentfield", field.fieldname());
                        child.getAdditionalData().put("idx", i + 1); // 1-based UI ordering

                        // Set tenantId safely, usually managed upstream but essential here
                        if (child.getTenantId() == null)
                            child.setTenantId(resource.getTenantId());

                        if (child.getName() == null && child.getId() == null) {
                            // We need ID handling! The DocumentService handles this normally.
                            // We will cheat slightly and assign UUID and default Name if missing.
                            child.setId(UUID.randomUUID());
                            child.setName(UUID.randomUUID().toString().substring(0, 8));
                            toInsert.add(child);
                        } else {
                            toUpdate.add(child);
                            toDelete.remove(child.getName());
                        }
                    }

                    if (!toDelete.isEmpty())
                        executeBatchDelete(childDef, toDelete);
                    if (!toUpdate.isEmpty())
                        executeBatchUpdate(childDef, toUpdate);
                    if (!toInsert.isEmpty())
                        executeBatchInsert(childDef, toInsert);
                }
            }
        }
    }

    private void executeBatchDelete(BResourceDefinition def, List<String> names) {
        String placeholders = String.join(", ", java.util.Collections.nCopies(names.size(), "?"));
        jdbcTemplate.update("DELETE FROM " + def.tableName() + " WHERE name IN (" + placeholders + ")",
                names.toArray());
    }

    private void executeBatchUpdate(BResourceDefinition def, List<BaobabDocument> docs) {
        for (BaobabDocument doc : docs) {
            executeUpdate(def, doc);
        }
    }

    private void executeBatchInsert(BResourceDefinition def, List<BaobabDocument> docs) {
        for (BaobabDocument doc : docs) {
            executeInsert(def, doc);
        }
    }

    private BaobabDocument mapRow(ResultSet resultSet, int rowNum, BResourceDefinition definition) throws SQLException {
        GenericDocument resource = new GenericDocument();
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
        resource.setData(additionalData);
        resource.syncTypedFieldsFromData();
        return resource;
    }

    private void appendTenantPredicate(BResourceDefinition definition, StringBuilder sql, List<Object> parameters) {
        if (definition.tenantScoped()) {
            sql.append(" AND tenant_id = ?");
            parameters.add(TenantContext.requireTenantId());
        }
    }

    private void enforceTenantConsistency(BResourceDefinition definition, BaobabDocument resource) {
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
                    FieldStorage.SYSTEM, true, null, true, true, null);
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
