package com.baobab.core.persistence;

import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.document.PendingRelatedDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.core.utils.BaobabTimeUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.time.Duration;

import static com.baobab.core.utils.BaobabTextUtils.toCamelCase;

/**
 * Superpowered persistence gateway for Baobab's metadata-driven document model.
 */
public class BaobabDB {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final BaobabListQueryPlanner listQueryPlanner;
    private final BResourceRegistry resourceRegistry;
    private final BaobabMetrics metrics;
    private final BaobabSqlDialect sqlDialect;

    public BaobabDB(ObjectMapper objectMapper, BaobabListQueryPlanner listQueryPlanner) {
        this(null, objectMapper, listQueryPlanner, null, null);
    }

    public BaobabDB(ObjectMapper objectMapper, BaobabListQueryPlanner listQueryPlanner, BaobabMetrics metrics) {
        this(null, objectMapper, listQueryPlanner, null, metrics);
    }

    public BaobabDB(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, BaobabListQueryPlanner listQueryPlanner) {
        this(jdbcTemplate, objectMapper, listQueryPlanner, null, null);
    }

    public BaobabDB(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            BaobabListQueryPlanner listQueryPlanner,
            BResourceRegistry resourceRegistry) {
        this(jdbcTemplate, objectMapper, listQueryPlanner, resourceRegistry, null);
    }

    public BaobabDB(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            BaobabListQueryPlanner listQueryPlanner,
            BResourceRegistry resourceRegistry,
            BaobabMetrics metrics) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.listQueryPlanner = listQueryPlanner;
        this.resourceRegistry = resourceRegistry;
        this.metrics = metrics;
        this.sqlDialect = listQueryPlanner == null ? BaobabSqlDialect.POSTGRESQL : listQueryPlanner.sqlDialect();
    }

    public PreparedInsertStatement prepareInsert(BResourceDefinition definition, BaobabDocument resource) {
        List<String> columns = new ArrayList<>(List.of(
                "id", "name", "tenant_id", "owner", "created_at", "modified_at",
                "created_by", "modified_by", "docstatus", "version"));
        List<Object> parameters = new ArrayList<>();
        parameters.add(resource.getId());
        parameters.add(resource.getName());
        parameters.add(resource.getTenantId());
        parameters.add(resource.getOwner());
        parameters.add(resource.getCreatedAt());
        parameters.add(resource.getModifiedAt());
        parameters.add(resource.getCreatedBy());
        parameters.add(resource.getModifiedBy());
        parameters.add(resource.getDocstatus());
        parameters.add(resource.getVersion());

        Map<String, Object> jsonbPayload = new LinkedHashMap<>(resource.getAdditionalData());

        // System relation fields
        String[] sysFields = {
                BaobabConstants.RelationFields.PARENT_ID,
                BaobabConstants.RelationFields.PARENTTYPE,
                BaobabConstants.RelationFields.PARENTFIELD,
                BaobabConstants.RelationFields.IDX };
        for (String sf : sysFields) {
            if (jsonbPayload.containsKey(sf)) {
                columns.add(sf);
                parameters.add(jsonbPayload.remove(sf));
            }
        }
        for (BFieldDefinition field : definition.fields()) {
            if (isColumnBackedField(field)) {
                columns.add(field.fieldname());
                parameters.add(readFieldValue(resource, field));
                jsonbPayload.remove(field.fieldname());
            } else if (field.fieldtype() == BFieldType.TABLE) {
                // Rows are stored in the child table; a copy here would go stale.
                jsonbPayload.remove(field.fieldname());
            }
        }

        columns.add("additional_data");
        parameters.add(writeJson(jsonbPayload));

        String sql = "INSERT INTO " + sqlDialect.tableName(definition.tableName()) +
                " (" + String.join(", ", columns) + ") VALUES (" + placeholders(columns.size() - 1) + ", " + sqlDialect.jsonParameter() + ")";
        parameters.replaceAll(sqlDialect::jdbcValue);
        return new PreparedInsertStatement(sql, Collections.unmodifiableList(new ArrayList<>(parameters)));
    }

    /** A document type's table as this database must write it, for SQL of your own. PostgreSQL needs it quoted. */
    public String table(String documentType) {
        return sqlDialect.tableName(metadata().getRequired(documentType).tableName());
    }

    public BaobabDocument save(BResourceDefinition definition, BaobabDocument resource) {
        return save(definition, resource, SaveOptions.defaultSave());
    }

    public BaobabDocument save(BResourceDefinition definition, BaobabDocument resource, SaveOptions saveOptions) {
        requireJdbcTemplate();
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(resource, "resource must not be null");
        Objects.requireNonNull(saveOptions, "saveOptions must not be null");
        long startedAt = System.nanoTime();
        int statementCount = 0;

        enforceTenantConsistency(definition, resource);
        if (saveOptions.appendOnly()) {
            statementCount += executeInsert(definition, resource);
        } else {
            int updated = executeUpdate(definition, resource);
            statementCount += updated > 0 ? 1 : 0;
            if (updated == 0) {
                // No row updated means a new document, unless the row is there with another version.
                if (resource.getVersion() != null && rowExists(definition, resource.getId())) {
                    throw new BaobabConflictException(definition.resourceName()
                            + " was changed since it was loaded. Reload and try again.");
                }
                statementCount += executeInsert(definition, resource);
            }
        }

        if (saveOptions.runDeltaEngine()) {
            statementCount += executeDeltaEngine(definition, resource);
        }
        if (saveOptions.flushRelatedDocuments()) {
            statementCount += flushPendingRelatedDocuments(definition, resource);
        }
        recordDbSaveMetric(startedAt, statementCount, definition.resourceName());
        return resource;
    }

    public <T extends BaobabDocument> T get(Class<T> type, String id, Fetch... fetches) {
        requireJdbcTemplate();
        String resourceName = type.getSimpleName();
        BResourceDefinition definition = metadata().getRequired(resourceName);

        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(id));
        appendTenantPredicate(definition, sql, parameters);

        long startedAt = System.nanoTime();
        BaobabRowMapper<T> mapper = new BaobabRowMapper<>(type, objectMapper, metrics);
        List<T> results = jdbcTemplate.query(sql.toString(), mapper, parameters.toArray());

        if (results.isEmpty())
            return null;
        T doc = results.get(0);

        hydrateFetches(doc, definition, type.getPackageName(), mergeDefaultFetches(definition, fetches, true));
        recordTimer(BaobabConstants.Metrics.DB_GET, startedAt, Map.of("resource", definition.resourceName()));
        return doc;
    }

    public <T extends BaobabDocument> T getById(Class<T> type, UUID id, Fetch... fetches) {
        requireJdbcTemplate();
        String resourceName = type.getSimpleName();
        BResourceDefinition definition = metadata().getRequired(resourceName);

        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE id = ?");
        List<Object> parameters = new ArrayList<>(List.of(id));
        appendTenantPredicate(definition, sql, parameters);

        long startedAt = System.nanoTime();
        BaobabRowMapper<T> mapper = new BaobabRowMapper<>(type, objectMapper, metrics);
        List<T> results = jdbcTemplate.query(sql.toString(), mapper, parameters.toArray());
        if (results.isEmpty()) {
            return null;
        }
        T doc = results.get(0);
        hydrateFetches(doc, definition, type.getPackageName(), mergeDefaultFetches(definition, fetches, true));
        recordTimer(BaobabConstants.Metrics.DB_GET, startedAt, Map.of("resource", definition.resourceName()));
        return doc;
    }

    public <T extends BaobabDocument> List<T> getList(Class<T> type, Map<String, Object> filters, Fetch... fetches) {
        requireJdbcTemplate();
        String resourceName = type.getSimpleName();
        BResourceDefinition definition = metadata().getRequired(resourceName);

        List<FilterCriterion> queryFilters = new ArrayList<>();
        if (filters != null) {
            filters.forEach((k, v) -> queryFilters.add(new FilterCriterion(k, SqlFilterOperator.EQ, v)));
        }

        ListQueryPlan plan = planList(definition, queryFilters, 1000, 0, currentTenantId(definition));
        long startedAt = System.nanoTime();
        BaobabRowMapper<T> mapper = new BaobabRowMapper<>(type, objectMapper, metrics);
        List<T> results = jdbcTemplate.query(plan.sql(), mapper, plan.parameters().toArray());
        Fetch[] mergedFetches = mergeDefaultFetches(definition, fetches, false);
        for (T doc : results) {
            hydrateFetches(doc, definition, type.getPackageName(), mergedFetches);
        }
        recordTimer(BaobabConstants.Metrics.DB_LIST, startedAt, Map.of("resource", definition.resourceName()));
        return results;
    }

    public <T extends BaobabDocument> List<T> getList(Class<T> type, List<FilterCriterion> filters, Fetch... fetches) {
        return getList(type, filters, 1000, 0, fetches);
    }

    public <T extends BaobabDocument> List<T> getList(Class<T> type, List<FilterCriterion> filters, int limit,
            int offset, Fetch... fetches) {
        return getList(type, filters, null, limit, offset, fetches);
    }

    /** A page of typed documents in {@code order} (newest first when null). */
    public <T extends BaobabDocument> List<T> getList(Class<T> type, List<FilterCriterion> filters, ListOrder order,
            int limit, int offset, Fetch... fetches) {
        requireJdbcTemplate();
        String resourceName = type.getSimpleName();
        BResourceDefinition definition = metadata().getRequired(resourceName);
        ListQueryPlan plan = listQueryPlanner.planListQuery(definition, filters, order, limit, offset,
                currentTenantId(definition));
        long startedAt = System.nanoTime();
        BaobabRowMapper<T> mapper = new BaobabRowMapper<>(type, objectMapper, metrics);
        List<T> results = jdbcTemplate.query(plan.sql(), mapper, plan.parameters().toArray());
        Fetch[] mergedFetches = mergeDefaultFetches(definition, fetches, false);
        for (T doc : results) {
            hydrateFetches(doc, definition, type.getPackageName(), mergedFetches);
        }
        recordTimer(BaobabConstants.Metrics.DB_LIST, startedAt, Map.of("resource", definition.resourceName()));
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
                BResourceDefinition childDef = metadata().getRequired(childResourceType);
                String childSql = "SELECT * FROM " + sqlDialect.tableName(childDef.tableName())
                        + " WHERE parent_id = ? AND parenttype = ? AND parentfield = ? ORDER BY idx ASC";

                try {
                    org.springframework.beans.BeanWrapper wrapper = org.springframework.beans.PropertyAccessorFactory
                            .forBeanPropertyAccess(doc);
                    String propertyName = toCamelCase(fetch.field());
                    Class<? extends BaobabDocument> childClass = resolveRelatedDocumentClass(pkg, childResourceType);
                    // A TABLE property is the authoritative typed contract. App document classes may
                    // be loaded outside core's loader; do not assign GenericDocument rows to List<Child>.
                    if (wrapper.isReadableProperty(propertyName)) {
                        var getter = wrapper.getPropertyDescriptor(propertyName).getReadMethod();
                        Class<?> elementClass = org.springframework.core.ResolvableType.forMethodReturnType(getter)
                                .asCollection().getGeneric(0).resolve();
                        // Use the declared element type when it names the child, or when the resolved class would
                        // not fit it (a List<GenericDocument> property, as on User.role_assignments).
                        if (elementClass != null && BaobabDocument.class.isAssignableFrom(elementClass)
                                && (elementClass.getSimpleName().equals(childResourceType)
                                    || !elementClass.isAssignableFrom(childClass))) {
                            childClass = elementClass.asSubclass(BaobabDocument.class);
                        }
                    }
                    List<BaobabDocument> children = queryRelatedDocuments(childClass, childDef, childSql,
                            doc.getId(), definition.resourceName(), fieldDef.fieldname());
                    if (wrapper.isWritableProperty(propertyName)) {
                        wrapper.setPropertyValue(propertyName, children);
                    } else {
                        doc.getAdditionalData().put(fetch.field(), children);
                    }
                } catch (Exception e) {
                    throw new BaobabPersistenceException("Failed to hydrate table field " + fetch.field(), e);
                }
            } else {
                Object linkValue = doc.getAdditionalData().get(fetch.field());
                if (linkValue == null) {
                    org.springframework.beans.BeanWrapper wrapper = org.springframework.beans.PropertyAccessorFactory
                            .forBeanPropertyAccess(doc);
                    String propertyName = toCamelCase(fetch.field());
                    if (wrapper.isReadableProperty(propertyName)) {
                        linkValue = wrapper.getPropertyValue(propertyName);
                    }
                }

                if (linkValue != null && fieldDef.options() != null) {
                    try {
                        String linkedResourceType = fieldDef.options();
                        BaobabDocument linkedDoc = null;
                        Class<? extends BaobabDocument> linkedClass = resolveRelatedDocumentClass(pkg, linkedResourceType);
                        UUID linkId = BaobabUuidUtils.toUuid(linkValue);
                        if (linkedClass == GenericDocument.class) {
                            linkedDoc = linkId != null
                                    ? getDocumentById(metadata().getRequired(linkedResourceType), linkId).orElse(null)
                                    : getDocument(metadata().getRequired(linkedResourceType), linkValue.toString()).orElse(null);
                        } else if (linkId != null) {
                            linkedDoc = getById(linkedClass, linkId);
                        } else {
                            linkedDoc = get(linkedClass, linkValue.toString());
                        }

                        org.springframework.beans.BeanWrapper wrapper = org.springframework.beans.PropertyAccessorFactory
                                .forBeanPropertyAccess(doc);
                        String docProp = toCamelCase(fetch.field()) + "Doc";
                        if (wrapper.isWritableProperty(docProp)) {
                            wrapper.setPropertyValue(docProp, linkedDoc);
                        } else {
                            doc.getAdditionalData().put(docProp, linkedDoc);
                        }
                    } catch (Exception e) {
                        throw new BaobabPersistenceException("Failed to hydrate link field " + fetch.field(), e);
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private List<BaobabDocument> queryRelatedDocuments(
            Class<? extends BaobabDocument> relatedClass,
            BResourceDefinition definition,
            String sql,
            Object... params) {
        if (relatedClass == GenericDocument.class) {
            return jdbcTemplate.query(sql, (resultSet, rowNum) -> mapRow(resultSet, rowNum, definition), params);
        }
        BaobabRowMapper<BaobabDocument> mapper = new BaobabRowMapper<>((Class<BaobabDocument>) relatedClass, objectMapper,
                metrics);
        return jdbcTemplate.query(sql, mapper, params);
    }

    @SuppressWarnings("unchecked")
    private Class<? extends BaobabDocument> resolveRelatedDocumentClass(String pkg, String resourceType) {
        if (pkg != null && !pkg.isBlank()) {
            try {
                return (Class<? extends BaobabDocument>) Class.forName(pkg + "." + resourceType);
            } catch (ClassNotFoundException ignored) {
                // Fall through to generic metadata-backed hydration.
            }
        }
        return GenericDocument.class;
    }

    public Optional<BaobabDocument> getDocument(BResourceDefinition definition, String name) {
        requireJdbcTemplate();
        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(name));
        appendTenantPredicate(definition, sql, parameters);

        List<BaobabDocument> results = jdbcTemplate.query(
                sql.toString(),
                (resultSet, rowNum) -> mapRow(resultSet, rowNum, definition),
                parameters.toArray());
        return results.stream().findFirst().map(document -> withTableRows(definition, document));
    }

    public Optional<BaobabDocument> getDocumentById(BResourceDefinition definition, UUID id) {
        requireJdbcTemplate();
        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE id = ?");
        List<Object> parameters = new ArrayList<>(List.of(id));
        appendTenantPredicate(definition, sql, parameters);

        List<BaobabDocument> results = jdbcTemplate.query(
                sql.toString(),
                (resultSet, rowNum) -> mapRow(resultSet, rowNum, definition),
                parameters.toArray());
        return results.stream().findFirst().map(document -> withTableRows(definition, document));
    }

    /** Table rows live in their child tables; a loaded record carries them like a typed document does. */
    private BaobabDocument withTableRows(BResourceDefinition definition, BaobabDocument document) {
        hydrateFetches(document, definition, null, mergeDefaultFetches(definition, null, true));
        return document;
    }

    /**
     * A raw row with its additional_data merged into the top level, as document values: the shape
     * {@code hydrateDocument} expects.
     */
    public static Map<String, Object> flattenRawRow(Map<String, Object> row) {
        Map<String, Object> flattened = new LinkedHashMap<>(row);
        Object additionalData = flattened.remove(BaobabConstants.FIELD_ADDITIONAL_DATA);
        if (additionalData instanceof Map<?, ?> values) {
            values.forEach((key, value) -> flattened.put(String.valueOf(key), value));
        }
        return flattened;
    }

    public Optional<Map<String, Object>> getRawRow(BResourceDefinition definition, String name, RawSqlMode mode) {
        requireJdbcTemplate();
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(mode, "mode must not be null");

        StringBuilder sql = new StringBuilder("SELECT * FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(name));
        appendRawModePredicate(definition, sql, parameters, mode);

        List<Map<String, Object>> results = jdbcTemplate.query(
                sql.toString(),
                (resultSet, rowNum) -> mapRawRow(resultSet),
                parameters.toArray());
        return results.stream().findFirst();
    }

    public List<Map<String, Object>> getRawList(
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            int limit,
            int offset,
            RawSqlMode mode) {
        return getRawList(definition, filters, limit, offset, mode, false);
    }

    /** A scoped summary reads only selected physical columns, leaving large JSON/trace data in storage. */
    public List<Map<String, Object>> getProjectedList(BResourceDefinition definition, List<FilterCriterion> filters,
            ListOrder order, List<String> fields, int limit, int offset) {
        requireJdbcTemplate();
        var plan = listQueryPlanner.planProjectedListQuery(definition, filters, order, fields, limit, offset, currentTenantId(definition));
        return jdbcTemplate.query(plan.sql(), (rs, index) -> {
            Map<String,Object> row = mapRawRow(rs);
            for (var field : definition.physicalFields())
                if (field.fieldtype() == BFieldType.DATETIME && row.containsKey(field.fieldname()))
                    row.put(field.fieldname(), BaobabTimeUtils.toInstant(row.get(field.fieldname())));
            return row;
        }, plan.parameters().toArray());
    }

    public List<Map<String, Object>> getRawList(
            BResourceDefinition definition,
            List<FilterCriterion> filters,
            int limit,
            int offset,
            RawSqlMode mode,
            boolean oldestFirst) {
        requireJdbcTemplate();
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(filters, "filters must not be null");
        Objects.requireNonNull(mode, "mode must not be null");

        String tenantId = mode == RawSqlMode.TENANT_SCOPED ? currentTenantId(definition) : null;
        ListQueryPlan plan = listQueryPlanner.planListQuery(
                definition,
                filters,
                limit,
                offset,
                tenantId,
                mode == RawSqlMode.TENANT_SCOPED,
                oldestFirst);
        return jdbcTemplate.query(plan.sql(), (resultSet, rowNum) -> mapRawRow(resultSet), plan.parameters().toArray());
    }

    public List<Map<String, Object>> getMapList(BResourceDefinition definition, List<FilterCriterion> filters, int limit,
            int offset) {
        requireJdbcTemplate();
        ListQueryPlan plan = planList(definition, filters, limit, offset, currentTenantId(definition));
        return jdbcTemplate.query(plan.sql(), (resultSet, rowNum) -> mapProjectionRow(resultSet, definition),
                plan.parameters().toArray());
    }

    public <V> V getValue(BResourceDefinition definition, String name, String fieldname, Class<V> valueType) {
        requireJdbcTemplate();
        BFieldDefinition field = resolveField(definition, fieldname);
        StringBuilder sql = new StringBuilder("SELECT ");
        if (isJsonbBackedField(field)) {
            sql.append(sqlDialect.jsonTextExpression(null, field.fieldname()));
        } else {
            sql.append(field.fieldname());
        }
        sql.append(" FROM ").append(sqlDialect.tableName(definition.tableName())).append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(name));
        appendTenantPredicate(definition, sql, parameters);
        Object value = jdbcTemplate.queryForObject(sql.toString(), Object.class, parameters.toArray());
        return convertValue(value, valueType);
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

    /** A page in {@code order} (newest first when null). */
    public List<? extends BaobabDocument> getList(BResourceDefinition definition, List<FilterCriterion> filters,
            ListOrder order, int limit, int offset) {
        requireJdbcTemplate();
        ListQueryPlan plan = listQueryPlanner.planListQuery(definition, filters, order, limit, offset,
                currentTenantId(definition));
        return jdbcTemplate.query(
                plan.sql(),
                (resultSet, rowNum) -> mapRow(resultSet, rowNum, definition),
                plan.parameters().toArray());
    }

    /** How many records a list with these filters holds across all pages, relation filters included. */
    public long countMatching(BResourceDefinition definition, List<FilterCriterion> filters) {
        requireJdbcTemplate();
        ListQueryPlan plan = listQueryPlanner.planCountQuery(definition, filters, currentTenantId(definition));
        Number count = jdbcTemplate.queryForObject(plan.sql(), Number.class, plan.parameters().toArray());
        return count == null ? 0 : count.longValue();
    }

    public boolean exists(BResourceDefinition definition, String name) {
        return count(definition, List.of(new FilterCriterion("name", SqlFilterOperator.EQ, name))) > 0;
    }

    public long count(BResourceDefinition definition, List<FilterCriterion> filters) {
        requireJdbcTemplate();
        QueryParts queryParts = buildFilterQuery(definition, filters, currentTenantId(definition));
        String sql = "SELECT COUNT(*) FROM " + sqlDialect.tableName(definition.tableName()) + queryParts.whereClause();
        Long result = jdbcTemplate.queryForObject(sql, Long.class, queryParts.parameters().toArray());
        return result == null ? 0 : result;
    }

    /**
     * Prepares the table of a single document type: refuses when a workspace holds more than one record, then names
     * an existing record after the type, so a type that becomes single keeps its one record.
     */
    public void adoptSingleRecord(BResourceDefinition definition) {
        requireJdbcTemplate();
        String table = sqlDialect.tableName(definition.tableName());
        Integer crowded = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM (SELECT tenant_id FROM " + table
                + " GROUP BY tenant_id HAVING COUNT(*) > 1) crowded", Integer.class);
        if (crowded != null && crowded > 0) {
            throw new BaobabValidationException(definition.resourceLabel() + " can be single only when each workspace has"
                    + " at most one record. Keep one and try again.");
        }
        jdbcTemplate.update("UPDATE " + table + " SET name = ? WHERE name <> ?",
                definition.resourceName(), definition.resourceName());
    }

    /**
     * Changes column-backed fields of one document only while its current values still match
     * {@code expected}, in a single statement. Returns false when another writer got there first,
     * so callers can claim work safely across server instances. Hooks and caches are not involved.
     */
    public boolean updateIf(
            BResourceDefinition definition,
            String name,
            Map<String, Object> expected,
            Map<String, Object> changes) {
        requireJdbcTemplate();
        List<String> assignments = new ArrayList<>();
        List<Object> parameters = new ArrayList<>();
        changes.forEach((fieldname, value) -> {
            assignments.add(requireColumn(definition, fieldname) + " = ?");
            parameters.add(sqlDialect.jdbcValue(value));
        });
        assignments.add("modified_at = ?");
        parameters.add(sqlDialect.jdbcValue(Instant.now()));
        StringBuilder sql = new StringBuilder("UPDATE ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" SET ").append(String.join(", ", assignments))
                .append(" WHERE name = ?");
        parameters.add(name);
        expected.forEach((fieldname, value) -> {
            String column = requireColumn(definition, fieldname);
            if (value == null) {
                sql.append(" AND ").append(column).append(" IS NULL");
            } else {
                sql.append(" AND ").append(column).append(" = ?");
                parameters.add(sqlDialect.jdbcValue(value));
            }
        });
        appendTenantPredicate(definition, sql, parameters);
        return jdbcTemplate.update(sql.toString(), parameters.toArray()) == 1;
    }

    private String requireColumn(BResourceDefinition definition, String fieldname) {
        BFieldDefinition field = resolveField(definition, fieldname);
        if (!isColumnBackedField(field)) {
            throw new BaobabConfigurationException(
                    definition.resourceName() + "." + fieldname + " is not stored in its own column");
        }
        return field.fieldname();
    }

    public void delete(BResourceDefinition definition, String name) {
        requireJdbcTemplate();
        StringBuilder idSql = new StringBuilder("SELECT id FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE name = ?");
        List<Object> idParameters = new ArrayList<>(List.of(name));
        appendTenantPredicate(definition, idSql, idParameters);
        for (UUID id : jdbcTemplate.query(idSql.toString(), (resultSet, rowNum) -> BaobabUuidUtils.toUuid(resultSet.getObject("id")),
                idParameters.toArray())) {
            deleteChildRows(definition, id);
        }

        StringBuilder sql = new StringBuilder("DELETE FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(name));
        appendTenantPredicate(definition, sql, parameters);
        jdbcTemplate.update(sql.toString(), parameters.toArray());
    }

    // Child rows reference their parent polymorphically, so no foreign key removes them.
    private void deleteChildRows(BResourceDefinition parent, UUID parentId) {
        for (BFieldDefinition field : parent.fields()) {
            if (field.fieldtype() != BFieldType.TABLE || field.options() == null) {
                continue;
            }
            BResourceDefinition childDef = metadata().getRequired(field.options());
            String scope = " WHERE parent_id = ? AND parenttype = ? AND parentfield = ?";
            Object[] parameters = { parentId, parent.resourceName(), field.fieldname() };
            for (UUID childId : jdbcTemplate.query("SELECT id FROM " + sqlDialect.tableName(childDef.tableName()) + scope,
                    (resultSet, rowNum) -> BaobabUuidUtils.toUuid(resultSet.getObject("id")), parameters)) {
                deleteChildRows(childDef, childId);
            }
            jdbcTemplate.update("DELETE FROM " + sqlDialect.tableName(childDef.tableName()) + scope, parameters);
        }
    }

    public ListQueryPlan planList(BResourceDefinition definition, List<FilterCriterion> filters, int limit, int offset,
            String tenantId) {
        return listQueryPlanner.planListQuery(definition, filters, limit, offset, tenantId);
    }

    private int executeInsert(BResourceDefinition definition, BaobabDocument resource) {
        PreparedInsertStatement statement = prepareInsert(definition, resource);
        return jdbcTemplate.update(statement.sql(), statement.parameters().toArray());
    }

    private int executeUpdate(BResourceDefinition definition, BaobabDocument resource) {
        List<String> assignments = new ArrayList<>();
        assignments.add("name = ?");
        assignments.add("owner = ?");
        assignments.add("modified_at = ?");
        assignments.add("created_by = ?");
        assignments.add("modified_by = ?");
        assignments.add("docstatus = ?");
        assignments.add("version = COALESCE(version, 0) + 1");
        List<Object> parameters = new ArrayList<>();
        parameters.add(resource.getName());
        parameters.add(resource.getOwner());
        parameters.add(resource.getModifiedAt());
        parameters.add(resource.getCreatedBy());
        parameters.add(resource.getModifiedBy());
        parameters.add(resource.getDocstatus());

        Map<String, Object> jsonbPayload = new LinkedHashMap<>(resource.getAdditionalData());

        String[] sysFields = {
                BaobabConstants.RelationFields.PARENT_ID,
                BaobabConstants.RelationFields.PARENTTYPE,
                BaobabConstants.RelationFields.PARENTFIELD,
                BaobabConstants.RelationFields.IDX };
        for (String sf : sysFields) {
            if (jsonbPayload.containsKey(sf)) {
                assignments.add(sf + " = ?");
                parameters.add(jsonbPayload.remove(sf));
            }
        }

        for (BFieldDefinition field : definition.fields()) {
            if (isColumnBackedField(field)) {
                assignments.add(field.fieldname() + " = ?");
                parameters.add(readFieldValue(resource, field));
                jsonbPayload.remove(field.fieldname());
            } else if (field.fieldtype() == BFieldType.TABLE) {
                jsonbPayload.remove(field.fieldname());
            }
        }
        assignments.add("additional_data = " + sqlDialect.jsonParameter());
        parameters.add(writeJson(jsonbPayload));
        parameters.add(resource.getId());

        StringBuilder sql = new StringBuilder("UPDATE ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" SET ")
                .append(String.join(", ", assignments))
                .append(" WHERE id = ?");

        if (definition.tenantScoped()) {
            sql.append(" AND tenant_id = ?");
            parameters.add(TenantContext.requireTenantId());
        }
        if (resource.getVersion() != null) {
            sql.append(" AND COALESCE(version, 0) = ?");
            parameters.add(resource.getVersion());
        }
        int updated = jdbcTemplate.update(sql.toString(), parameters.stream().map(sqlDialect::jdbcValue).toArray());
        if (updated > 0 && resource.getVersion() != null) {
            resource.setVersion(resource.getVersion() + 1);
        }
        return updated;
    }

    private boolean rowExists(BResourceDefinition definition, UUID id) {
        if (id == null) {
            return false;
        }
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE id = ?");
        List<Object> parameters = new ArrayList<>(List.of(id));
        appendTenantPredicate(definition, sql, parameters);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class,
                parameters.stream().map(sqlDialect::jdbcValue).toArray());
        return count != null && count > 0;
    }

    @SuppressWarnings("unchecked")
    private int executeDeltaEngine(BResourceDefinition definition, BaobabDocument resource) {
        int statementCount = 0;
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldtype() == BFieldType.TABLE) {
                String childResourceType = field.options();
                if (childResourceType == null)
                    continue;
                BResourceDefinition childDef = metadata().getRequired(childResourceType);

                org.springframework.beans.BeanWrapper wrapper = org.springframework.beans.PropertyAccessorFactory
                        .forBeanPropertyAccess(resource);
                List<BaobabDocument> incomingChildren = null;
                String propertyName = toCamelCase(field.fieldname());
                if (wrapper.isReadableProperty(propertyName)) {
                    incomingChildren = (List<BaobabDocument>) wrapper.getPropertyValue(propertyName);
                } else {
                    incomingChildren = (List<BaobabDocument>) resource.getAdditionalData().get(field.fieldname());
                }
                if (incomingChildren != null) {
                    Map<UUID, StoredChildRow> stored = new LinkedHashMap<>();
                    jdbcTemplate.query("SELECT * FROM " + sqlDialect.tableName(childDef.tableName())
                                    + " WHERE parent_id = ? AND parenttype = ? AND parentfield = ?",
                            (resultSet, rowNum) -> new StoredChildRow(mapRawRow(resultSet)),
                            resource.getId(), definition.resourceName(), field.fieldname())
                            .forEach(row -> stored.put(row.id(), row));

                    List<BaobabDocument> toInsert = new ArrayList<>();
                    List<BaobabDocument> toUpdate = new ArrayList<>();
                    Set<UUID> toDelete = new LinkedHashSet<>(stored.keySet());
                    statementCount++;

                    for (int i = 0; i < incomingChildren.size(); i++) {
                        BaobabDocument child = incomingChildren.get(i);
                        child.getAdditionalData().put(BaobabConstants.RelationFields.PARENT_ID, resource.getId());
                        child.getAdditionalData().put(BaobabConstants.RelationFields.PARENTTYPE, definition.resourceName());
                        child.getAdditionalData().put(BaobabConstants.RelationFields.PARENTFIELD, field.fieldname());
                        child.getAdditionalData().put(BaobabConstants.RelationFields.IDX, i + 1); // 1-based UI ordering
                        StoredChildRow existing = child.getId() == null ? null : stored.get(child.getId());
                        if (existing != null) {
                            existing.keepOrigin(child);
                        }
                        child.setOwner(child.getOwner() != null ? child.getOwner() : resource.getOwner());
                        child.setDocstatus(child.getDocstatus() != null ? child.getDocstatus() : 0);
                        child.setModifiedAt(resource.getModifiedAt());
                        if (child.getCreatedAt() == null) {
                            child.setCreatedAt(resource.getCreatedAt());
                        }

                        // Set tenantId safely, usually managed upstream but essential here
                        if (child.getTenantId() == null)
                            child.setTenantId(resource.getTenantId());
                        if (child.getId() == null) {
                            child.setId(UUID.randomUUID());
                        }
                        if (child.getName() == null || child.getName().isBlank()) {
                            child.setName(child.getId().toString());
                        }
                        if (child.getCreatedBy() == null || child.getCreatedBy().isBlank()) {
                            child.setCreatedBy(resource.getCreatedBy());
                        }
                        if (child.getModifiedBy() == null || child.getModifiedBy().isBlank()) {
                            child.setModifiedBy(resource.getModifiedBy());
                        }
                        if (existing == null) {
                            toInsert.add(child);
                            continue;
                        }
                        toDelete.remove(child.getId());
                        ChildRowValues values = childRowValues(childDef, child);
                        if (existing.matches(values.columns(), values.additionalData(), objectMapper)) {
                            existing.keepHistory(child);
                        } else {
                            child.setModifiedBy(resource.getModifiedBy() != null ? resource.getModifiedBy() : child.getModifiedBy());
                            child.setVersion(existing.nextVersion());
                            toUpdate.add(child);
                        }
                    }

                    if (!toDelete.isEmpty())
                        statementCount += executeBatchDelete(childDef, List.copyOf(toDelete));
                    if (!toUpdate.isEmpty())
                        statementCount += executeBatchUpdate(childDef, toUpdate);
                    if (!toInsert.isEmpty())
                        statementCount += executeBatchInsert(childDef, toInsert);
                }
            }
        }
        return statementCount;
    }

    private int executeBatchDelete(BResourceDefinition def, List<UUID> ids) {
        String placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        jdbcTemplate.update("DELETE FROM " + sqlDialect.tableName(def.tableName()) + " WHERE id IN (" + placeholders + ")",
                ids.toArray());
        return 1;
    }

    private Fetch[] mergeDefaultFetches(BResourceDefinition definition, Fetch[] fetches, boolean includeTablesByDefault) {
        List<Fetch> merged = new ArrayList<>();
        if (includeTablesByDefault) {
            for (BFieldDefinition field : definition.fields()) {
                if (field.fieldtype() == BFieldType.TABLE) {
                    merged.add(Fetch.table(field.fieldname()));
                }
            }
        }
        if (fetches != null) {
            for (Fetch fetch : fetches) {
                boolean alreadyPresent = merged.stream()
                        .anyMatch(existing -> existing.field().equals(fetch.field()) && existing.isTable() == fetch.isTable());
                if (!alreadyPresent) {
                    merged.add(fetch);
                }
            }
        }
        return merged.toArray(Fetch[]::new);
    }

    private int executeBatchUpdate(BResourceDefinition def, List<BaobabDocument> docs) {
        if (docs.isEmpty()) {
            return 0;
        }
        List<String> assignments = new ArrayList<>(List.of("modified_at = ?", "created_by = ?", "modified_by = ?", "version = ?"));
        childRowValues(def, docs.get(0)).columns().keySet().forEach(column -> assignments.add(column + " = ?"));
        assignments.add("additional_data = " + sqlDialect.jsonParameter());
        String sql = "UPDATE " + sqlDialect.tableName(def.tableName()) + " SET " + String.join(", ", assignments)
                + " WHERE id = ?" + (def.tenantScoped() ? " AND tenant_id = ?" : "");

        jdbcTemplate.batchUpdate(sql, docs, docs.size(), (preparedStatement, doc) -> {
            int index = 1;
            preparedStatement.setObject(index++, sqlDialect.jdbcValue(doc.getModifiedAt()));
            preparedStatement.setObject(index++, doc.getCreatedBy());
            preparedStatement.setObject(index++, doc.getModifiedBy());
            preparedStatement.setObject(index++, doc.getVersion());
            ChildRowValues values = childRowValues(def, doc);
            for (Object value : values.columns().values()) {
                preparedStatement.setObject(index++, sqlDialect.jdbcValue(value));
            }
            preparedStatement.setObject(index++, writeJson(values.additionalData()));
            preparedStatement.setObject(index++, doc.getId());
            if (def.tenantScoped()) {
                preparedStatement.setObject(index, TenantContext.requireTenantId());
            }
        });
        return 1;
    }

    /** What a save writes for a child row, apart from its history; the same columns in the same order for every row. */
    private record ChildRowValues(Map<String, Object> columns, Map<String, Object> additionalData) {}

    private ChildRowValues childRowValues(BResourceDefinition definition, BaobabDocument child) {
        Map<String, Object> columns = new LinkedHashMap<>();
        columns.put("owner", child.getOwner());
        columns.put("docstatus", child.getDocstatus());
        Map<String, Object> additionalData = new LinkedHashMap<>(child.getAdditionalData());
        for (String relation : List.of(BaobabConstants.RelationFields.PARENT_ID, BaobabConstants.RelationFields.PARENTTYPE,
                BaobabConstants.RelationFields.PARENTFIELD, BaobabConstants.RelationFields.IDX)) {
            columns.put(relation, additionalData.remove(relation));
        }
        for (BFieldDefinition field : definition.fields()) {
            if (isColumnBackedField(field)) {
                columns.put(field.fieldname(), readFieldValue(child, field));
                additionalData.remove(field.fieldname());
            }
        }
        return new ChildRowValues(columns, additionalData);
    }

    private int executeBatchInsert(BResourceDefinition def, List<BaobabDocument> docs) {
        if (docs.isEmpty()) {
            return 0;
        }
        PreparedInsertStatement template = prepareInsert(def, docs.get(0));
        jdbcTemplate.batchUpdate(template.sql(), docs, docs.size(), (preparedStatement, doc) -> {
            PreparedInsertStatement statement = prepareInsert(def, doc);
            for (int index = 0; index < statement.parameters().size(); index++) {
                preparedStatement.setObject(index + 1, statement.parameters().get(index));
            }
        });
        return 1;
    }

    private BaobabDocument mapRow(ResultSet resultSet, int rowNum, BResourceDefinition definition) throws SQLException {
        GenericDocument resource = new GenericDocument();
        resource.setResourceType(definition.resourceName());
        resource.setId(BaobabUuidUtils.toUuid(resultSet.getObject("id")));
        resource.setName(resultSet.getString("name"));
        resource.setTenantId(resultSet.getString("tenant_id"));
        resource.setOwner(resultSet.getString("owner"));
        resource.setCreatedAt(BaobabTimeUtils.toInstant(resultSet.getObject("created_at")));
        resource.setModifiedAt(BaobabTimeUtils.toInstant(resultSet.getObject("modified_at")));
        resource.setCreatedBy(resultSet.getString("created_by"));
        resource.setModifiedBy(resultSet.getString("modified_by"));
        resource.setDocstatus((Integer) resultSet.getObject("docstatus"));
        Object versionValue = resultSet.getObject("version");
        if (versionValue != null) {
            resource.setVersion(((Number) versionValue).longValue());
        }

        Map<String, Object> additionalData = new LinkedHashMap<>();
        for (BFieldDefinition field : definition.fields()) {
            if (isColumnBackedField(field)) {
                additionalData.put(field.fieldname(), columnValue(resultSet.getObject(field.fieldname())));
            }
        }
        additionalData.putAll(readAdditionalData(resultSet.getObject("additional_data")));
        resource.setData(additionalData);
        return resource;
    }

    private Map<String, Object> mapProjectionRow(ResultSet resultSet, BResourceDefinition definition) throws SQLException {
        Map<String, Object> projection = new LinkedHashMap<>();
        projection.put("id", BaobabUuidUtils.toUuid(resultSet.getObject("id")));
        projection.put("name", resultSet.getString("name"));
        projection.put("tenant_id", resultSet.getString("tenant_id"));
        projection.put("owner", resultSet.getString("owner"));
        projection.put("created_at", BaobabTimeUtils.toInstant(resultSet.getObject("created_at")));
        projection.put("modified_at", BaobabTimeUtils.toInstant(resultSet.getObject("modified_at")));
        projection.put("created_by", resultSet.getString("created_by"));
        projection.put("modified_by", resultSet.getString("modified_by"));
        projection.put("docstatus", resultSet.getObject("docstatus"));
        Object versionValue = resultSet.getObject("version");
        projection.put("version", versionValue == null ? null : ((Number) versionValue).longValue());
        for (BFieldDefinition field : definition.fields()) {
            if (isColumnBackedField(field)) {
                projection.put(field.fieldname(), columnValue(resultSet.getObject(field.fieldname())));
            }
        }
        projection.putAll(readAdditionalData(resultSet.getObject("additional_data")));
        return projection;
    }

    private Map<String, Object> mapRawRow(ResultSet resultSet) throws SQLException {
        Map<String, Object> row = new LinkedHashMap<>();
        var metaData = resultSet.getMetaData();
        int columnCount = metaData.getColumnCount();
        for (int i = 1; i <= columnCount; i++) {
            String columnName = metaData.getColumnName(i).toLowerCase();
            Object value = resultSet.getObject(i);
            if ("id".equals(columnName)) {
                row.put(columnName, BaobabUuidUtils.toUuid(value));
                continue;
            }
            if ("created_at".equals(columnName) || "modified_at".equals(columnName)) {
                row.put(columnName, BaobabTimeUtils.toInstant(value));
                continue;
            }
            if ("additional_data".equals(columnName)) {
                row.put(columnName, readAdditionalData(value));
                continue;
            }
            row.put(columnName, columnValue(value));
        }
        return row;
    }

    /** H2 returns long text columns as CLOBs; read them as text so they map like PostgreSQL's strings. */
    private static Object columnValue(Object value) throws SQLException {
        return value instanceof java.sql.Clob ? BaobabJsonUtils.columnText(value) : value;
    }

    private void appendTenantPredicate(BResourceDefinition definition, StringBuilder sql, List<Object> parameters) {
        if (definition.tenantScoped()) {
            sql.append(" AND tenant_id = ?");
            parameters.add(TenantContext.requireTenantId());
        }
    }

    private void appendRawModePredicate(
            BResourceDefinition definition,
            StringBuilder sql,
            List<Object> parameters,
            RawSqlMode mode) {
        if (mode == RawSqlMode.TENANT_SCOPED) {
            appendTenantPredicate(definition, sql, parameters);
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
            throw new BaobabValidationException("Resource tenantId does not match the active tenant context");
        }
    }

    private String currentTenantId(BResourceDefinition definition) {
        return definition.tenantScoped() ? TenantContext.requireTenantId() : null;
    }

    private Map<String, Object> readAdditionalData(Object value) {
        String json;
        try {
            json = BaobabJsonUtils.columnText(value);
        } catch (SQLException e) {
            throw new BaobabPersistenceException("Failed to read additional_data CLOB", e);
        }
        if (json == null)
            return Collections.emptyMap();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (JsonProcessingException e) {
            throw new BaobabPersistenceException("Failed to deserialize additional_data", e);
        }
    }

    private String writeJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new BaobabPersistenceException("Failed to serialize additional_data", e);
        }
    }

    private String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    private Object readFieldValue(BaobabDocument resource, BFieldDefinition field) {
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(resource);
        String propertyName = toCamelCase(field.fieldname());
        Object value;
        if (wrapper.isReadableProperty(propertyName)) {
            value = wrapper.getPropertyValue(propertyName);
        } else {
            value = resource.getData().get(field.fieldname());
        }
        if (value instanceof String textValue && textValue.isBlank() && field.fieldtype() != BFieldType.DATA
                && field.fieldtype() != BFieldType.SELECT
                && field.fieldtype() != BFieldType.TEXT) {
            return null;
        }
        if (field.fieldtype() == BFieldType.LINK && value instanceof String textValue) {
            return BaobabUuidUtils.toUuid(textValue);
        }
        return value;
    }

    private void requireJdbcTemplate() {
        if (jdbcTemplate == null)
            throw new BaobabConfigurationException("Missing JDBC support");
    }

    public List<Map<String, Object>> sql(
            BResourceDefinition definition,
            String sql,
            List<?> parameters,
            RawSqlMode mode) {
        requireJdbcTemplate();
        Objects.requireNonNull(sql, "sql must not be null");
        Objects.requireNonNull(parameters, "parameters must not be null");
        Objects.requireNonNull(mode, "mode must not be null");

        ReadOnlySql.requireReadOnly(sql);

        List<Object> effectiveParameters = new ArrayList<>(parameters);
        String effectiveSql = sql;

        // Without a definition the query may read any table, so it is scoped like a tenant-owned one.
        if ((definition == null || definition.tenantScoped()) && mode == RawSqlMode.TENANT_SCOPED) {
            if (!sql.toLowerCase(java.util.Locale.ROOT).contains("tenant_id")) {
                throw new BaobabValidationException(
                        "Tenant-scoped raw SQL must project tenant_id so it can be wrapped safely");
            }
            effectiveSql = "SELECT * FROM (" + sql + ") AS baobab_raw WHERE tenant_id = ?";
            effectiveParameters.add(TenantContext.requireTenantId());
        }

        String query = effectiveSql;
        return readOnly(() -> jdbcTemplate.queryForList(query, effectiveParameters.toArray()));
    }

    /**
     * Runs a raw read so that nothing it does can last: in its own transaction, or a savepoint
     * inside the caller's, which is always rolled back. PostgreSQL also refuses writes outright.
     */
    private <T> T readOnly(java.util.function.Supplier<T> read) {
        TransactionTemplate transaction = new TransactionTemplate(
                new DataSourceTransactionManager(Objects.requireNonNull(jdbcTemplate.getDataSource())));
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        return transaction.execute(status -> {
            status.setRollbackOnly();
            if (status.isNewTransaction() && !status.hasSavepoint() && sqlDialect == BaobabSqlDialect.POSTGRESQL) {
                jdbcTemplate.execute("SET TRANSACTION READ ONLY");
            }
            return read.get();
        });
    }

    private record QueryParts(String whereClause, List<Object> parameters) {
    }

    private BFieldDefinition resolveField(BResourceDefinition definition, String fieldname) {
        return BaobabListQueryPlanner.systemField(fieldname).orElseGet(() -> definition.getRequiredField(fieldname));
    }

    @SuppressWarnings("unchecked")
    private <V> V convertValue(Object value, Class<V> valueType) {
        if (value == null) {
            return null;
        }
        if (valueType.isInstance(value)) {
            return (V) value;
        }
        if (valueType == String.class) {
            return (V) value.toString();
        }
        if (valueType == Integer.class) {
            return (V) Integer.valueOf(value.toString());
        }
        if (valueType == Long.class) {
            return (V) Long.valueOf(value.toString());
        }
        if (valueType == Double.class) {
            return (V) Double.valueOf(value.toString());
        }
        if (valueType == Boolean.class) {
            return (V) Boolean.valueOf(value.toString());
        }
        return objectMapper.convertValue(value, valueType);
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
            String expression = isJsonbBackedField(field)
                    ? sqlDialect.jsonTextExpression(null, field.fieldname())
                    : field.fieldname();
            where.append(" AND ").append(filter.operator().predicate(expression,
                    FilterValues.toBind(field, filter, resourceRegistry), parameters));
        }
        return new QueryParts(where.toString(), Collections.unmodifiableList(new ArrayList<>(parameters)));
    }

    private boolean isColumnBackedField(BFieldDefinition field) {
        return field.storage() == FieldStorage.PHYSICAL
                || field.storage() == FieldStorage.SYSTEM;
    }

    private boolean isJsonbBackedField(BFieldDefinition field) {
        return !isColumnBackedField(field) && field.fieldtype() != BFieldType.TABLE;
    }

    private int flushPendingRelatedDocuments(BResourceDefinition definition, BaobabDocument parent) {
        if (parent.getPendingRelatedDocuments().isEmpty()) {
            return 0;
        }

        List<PendingRelatedDocument> pending = parent.getPendingRelatedDocuments();
        parent.clearPendingRelatedDocuments();
        int statementCount = 0;

        for (PendingRelatedDocument related : pending) {
            BaobabDocument child = related.document();
            BResourceDefinition childDefinition = metadata().getRequired(related.resourceName());

            child.setTenantId(parent.getTenantId());
            child.setOwner(child.getOwner() != null ? child.getOwner() : parent.getOwner());
            child.setCreatedBy(child.getCreatedBy() != null ? child.getCreatedBy() : parent.getModifiedBy());
            child.setModifiedBy(child.getModifiedBy() != null ? child.getModifiedBy() : parent.getModifiedBy());
            child.setCreatedAt(child.getCreatedAt() != null ? child.getCreatedAt() : parent.getModifiedAt());
            child.setModifiedAt(child.getModifiedAt() != null ? child.getModifiedAt() : parent.getModifiedAt());
            child.setDocstatus(child.getDocstatus() != null ? child.getDocstatus() : 0);

            child.getData().put(related.parentDocumentTypeField(), definition.resourceName());
            child.getData().put(related.parentIdField(), parent.getId());

            save(childDefinition, child, SaveOptions.appendOnlyInsert());
            statementCount++;
        }
        return statementCount;
    }

    private BResourceRegistry metadata() {
        if (resourceRegistry != null) {
            return resourceRegistry;
        }
        return com.baobab.core.Baobab.meta();
    }

    private void recordDbSaveMetric(long startedAt, int statementCount, String resourceName) {
        if (metrics == null) {
            return;
        }
        metrics.recordTimer(
                BaobabConstants.Metrics.DB_SAVE,
                Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                Map.of(
                        "resource", resourceName,
                        "statements", Integer.toString(statementCount)));
    }

    private void recordTimer(String metricName, long startedAt, Map<String, String> tags) {
        if (metrics == null) {
            return;
        }
        metrics.recordTimer(metricName, Duration.ofNanos(System.nanoTime() - startedAt).toMillis(), tags);
    }
}
