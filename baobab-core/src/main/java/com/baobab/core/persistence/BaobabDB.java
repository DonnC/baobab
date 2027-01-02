package com.baobab.core.persistence;

import com.baobab.core.Baobab;
import com.baobab.core.security.TenantExecution;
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
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabTimeUtils;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.core.ResolvableType;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

    /** The database the workspace runs on, for code that must differ (PostgreSQL roles, H2 in development). */
    public BaobabSqlDialect sqlDialect() {
        return sqlDialect;
    }
    private final DocumentRows rows;
    private final ChildRows childRows;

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
        this.rows = new DocumentRows(objectMapper);
        this.childRows = new ChildRows(this, jdbcTemplate, sqlDialect, rows, objectMapper);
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
            if (DocumentRows.isColumn(field)) {
                columns.add(field.fieldname());
                parameters.add(rows.read(resource, field));
                jsonbPayload.remove(field.fieldname());
            } else if (field.fieldtype() == BFieldType.TABLE) {
                // Rows are stored in the child table; a copy here would go stale.
                jsonbPayload.remove(field.fieldname());
            }
        }

        columns.add("additional_data");
        parameters.add(rows.json(jsonbPayload));

        String sql = "INSERT INTO " + sqlDialect.tableName(definition.tableName()) +
                " (" + String.join(", ", columns) + ") VALUES (" + placeholders(columns.size() - 1) + ", " + sqlDialect.jsonParameter() + ")";
        parameters.replaceAll(sqlDialect::jdbcValue);
        return new PreparedInsertStatement(sql, Collections.unmodifiableList(new ArrayList<>(parameters)));
    }

    /** A document type's table as this database must write it, for SQL of your own. PostgreSQL needs it quoted. */
    public String table(String documentType) {
        return sqlDialect.tableName(metadata().getRequired(documentType).tableName());
    }

    /**
     * Locks one record until the current transaction ends, so two commands on the same record run one after the
     * other while commands on other records go on. Read-only {@link com.baobab.core.Baobab#sql} can't lock; this is
     * the supported way, written for whichever database runs. True when the record exists in this workspace.
     */
    public boolean lock(String documentType, String name) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new BaobabPersistenceException("A record lock lasts until its transaction ends, so lock "
                    + documentType + " inside one: Baobab.transaction(() -> ...) or a @Transactional method.");
        }
        List<Object> found = jdbcTemplate.queryForList("SELECT id FROM " + table(documentType)
                + " WHERE tenant_id = ? AND name = ? FOR UPDATE", Object.class, TenantContext.requireTenantId(), name);
        return !found.isEmpty();
    }

    public BaobabDocument save(BResourceDefinition definition, BaobabDocument resource) {
        return save(definition, resource, SaveOptions.defaultSave());
    }

    public BaobabDocument save(BResourceDefinition definition, BaobabDocument resource, SaveOptions saveOptions) {
        requireJdbcTemplate();
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(resource, "resource must not be null");
        Objects.requireNonNull(saveOptions, "saveOptions must not be null");
        enforceTenantConsistency(definition, resource);
        if (saveOptions.runDeltaEngine()) childRows.requireStorable(definition, resource);
        // One transaction for the record and its rows (or the caller's, when there is one), so a refused or failed
        // row save never leaves the record half written.
        DataSource dataSource = jdbcTemplate.getDataSource();
        if (dataSource == null) return saveInTransaction(definition, resource, saveOptions); // a template without a data source, as in unit tests
        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        return transaction.execute(status -> saveInTransaction(definition, resource, saveOptions));
    }

    private BaobabDocument saveInTransaction(BResourceDefinition definition, BaobabDocument resource, SaveOptions saveOptions) {
        long startedAt = System.nanoTime();
        int statementCount = 0;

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
            statementCount += childRows.save(definition, resource);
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
                    BeanWrapper wrapper = PropertyAccessorFactory
                            .forBeanPropertyAccess(doc);
                    String propertyName = toCamelCase(fetch.field());
                    Class<? extends BaobabDocument> childClass = resolveRelatedDocumentClass(pkg, childResourceType);
                    // A TABLE property is the authoritative typed contract. App document classes may
                    // be loaded outside core's loader; do not assign GenericDocument rows to List<Child>.
                    if (wrapper.isReadableProperty(propertyName)) {
                        var getter = wrapper.getPropertyDescriptor(propertyName).getReadMethod();
                        Class<?> elementClass = ResolvableType.forMethodReturnType(getter)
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
                    BeanWrapper wrapper = PropertyAccessorFactory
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

                        BeanWrapper wrapper = PropertyAccessorFactory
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
            return jdbcTemplate.query(sql, (resultSet, rowNum) -> rows.document(resultSet, rowNum, definition), params);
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
                (resultSet, rowNum) -> rows.document(resultSet, rowNum, definition),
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
                (resultSet, rowNum) -> rows.document(resultSet, rowNum, definition),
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
                (resultSet, rowNum) -> rows.raw(resultSet),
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
            Map<String,Object> row = rows.raw(rs);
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
        return jdbcTemplate.query(plan.sql(), (resultSet, rowNum) -> rows.raw(resultSet), plan.parameters().toArray());
    }

    /**
     * Every raw row the filters match, a page at a time in id order (see {@link BaobabPages}); returns how many. For
     * framework loops that must not stop at a page size, such as scheduled jobs and repairs.
     */
    public long eachRawPage(BResourceDefinition definition, List<FilterCriterion> filters, RawSqlMode mode, int size,
                            Consumer<List<Map<String, Object>>> work) {
        requireJdbcTemplate();
        int pageSize = BaobabPages.size(size);
        String tenantId = mode == RawSqlMode.TENANT_SCOPED ? currentTenantId(definition) : null;
        Object after = null;
        long seen = 0;
        while (true) {
            List<FilterCriterion> paged = new ArrayList<>(filters);
            if (after != null) paged.add(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.GT, after));
            ListQueryPlan plan = listQueryPlanner.planListQuery(definition, paged, ListOrder.ascending(BaobabConstants.FIELD_ID),
                    pageSize, tenantId, mode == RawSqlMode.TENANT_SCOPED);
            List<Map<String, Object>> page = jdbcTemplate.query(plan.sql(), (resultSet, rowNum) -> rows.raw(resultSet), plan.parameters().toArray());
            if (page.isEmpty()) return seen;
            work.accept(page);
            seen += page.size();
            if (page.size() < pageSize) return seen;
            after = page.get(page.size() - 1).get(BaobabConstants.FIELD_ID);
        }
    }

    public List<Map<String, Object>> getMapList(BResourceDefinition definition, List<FilterCriterion> filters, int limit,
            int offset) {
        requireJdbcTemplate();
        ListQueryPlan plan = planList(definition, filters, limit, offset, currentTenantId(definition));
        return jdbcTemplate.query(plan.sql(), (resultSet, rowNum) -> rows.projection(resultSet, definition),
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
        return rows.convert(value, valueType);
    }

    public List<? extends BaobabDocument> getList(BResourceDefinition definition, List<FilterCriterion> filters,
            int limit,
            int offset) {
        requireJdbcTemplate();
        ListQueryPlan plan = planList(definition, filters, limit, offset, currentTenantId(definition));
        return jdbcTemplate.query(
                plan.sql(),
                (resultSet, rowNum) -> rows.document(resultSet, rowNum, definition),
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
                (resultSet, rowNum) -> rows.document(resultSet, rowNum, definition),
                plan.parameters().toArray());
    }

    /** How many records a list with these filters holds across all pages, relation filters included. */
    public long countMatching(BResourceDefinition definition, List<FilterCriterion> filters) {
        requireJdbcTemplate();
        ListQueryPlan plan = listQueryPlanner.planCountQuery(definition, filters, currentTenantId(definition));
        Number count = jdbcTemplate.queryForObject(plan.sql(), Number.class, plan.parameters().toArray());
        return count == null ? 0 : count.longValue();
    }

    /** As {@link #countMatching(BResourceDefinition, List)}, but stops counting at {@code cap}. */
    public long countMatching(BResourceDefinition definition, List<FilterCriterion> filters, int cap) {
        requireJdbcTemplate();
        ListQueryPlan plan = listQueryPlanner.planCountQuery(definition, filters, currentTenantId(definition), cap);
        Number count = jdbcTemplate.queryForObject(plan.sql(), Number.class, plan.parameters().toArray());
        return count == null ? 0 : count.longValue();
    }

    /**
     * Makes saves that use the same {@code key} in this workspace take turns until the current transaction ends: for
     * rules such as "one manager per unit", which read before they write and would otherwise both pass when two
     * people save at once. Hold it only around the check and the save; use a key as narrow as the rule (the unit and
     * the responsibility, not the whole table). On PostgreSQL a transaction-scoped advisory lock, released on commit or
     * rollback and safe with a pooler in transaction mode; H2, for development, runs one save at a time anyway.
     */
    public void lockUntilCommit(String key) {
        requireJdbcTemplate();
        if (sqlDialect != BaobabSqlDialect.POSTGRESQL) return;
        String tenant = TenantContext.current().map(TenantExecution::tenantId).orElse("");
        try {
            jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtext(?), hashtext(?))", resultSet -> null,
                    "baobab-app:" + (tenant == null ? "" : tenant), key);
        } catch (PessimisticLockingFailureException busy) {
            throw new BaobabConflictException(
                    "Someone else was saving related records at the same moment, so nothing was saved. Try again.", busy);
        }
    }

    /** Most groups {@link #countBy} returns. */
    public static final int MAX_GROUPS = 1_000;

    /**
     * How many records match, for each value of {@code field}, in one query: for example current assignments per unit
     * for the units on screen. Values with no records are left out. Bound the groups with a filter on the field (an IN
     * list); at most {@value #MAX_GROUPS} groups come back. No permission checks: callers decide what may be counted.
     */
    public Map<Object, Long> countBy(BResourceDefinition definition, List<FilterCriterion> filters, String field) {
        requireJdbcTemplate();
        ListQueryPlan plan = listQueryPlanner.planGroupCountQuery(definition, filters, field, currentTenantId(definition), MAX_GROUPS);
        Map<Object, Long> counts = new LinkedHashMap<>();
        jdbcTemplate.query(plan.sql(), resultSet -> {
            Object group = resultSet.getObject("grp");
            if (group != null) counts.put(group instanceof UUID || group instanceof String ? group : String.valueOf(group), resultSet.getLong("cnt"));
        }, plan.parameters().toArray());
        return counts;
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
    /** Whether any record of the type, in any workspace, has this status (see {@code BaobabConstants.DOCSTATUS_*}). */
    /**
     * The parents (type and id) of child rows of {@code child} whose Link column {@code linkField} holds {@code id}, at most
     * {@code limit}: one query on the child table, for checks such as "submitted invoices still list this item".
     */
    public List<Map.Entry<String, UUID>> parentsOfRowsLinking(BResourceDefinition child, String linkField, UUID id, int limit) {
        requireJdbcTemplate();
        String table = sqlDialect.tableName(child.tableName());
        String sql = "SELECT DISTINCT " + BaobabConstants.RelationFields.PARENTTYPE + ", " + BaobabConstants.RelationFields.PARENT_ID
                + " FROM " + table + " WHERE " + linkField + " = ?"
                + (child.tenantScoped() ? " AND tenant_id = ?" : "") + " FETCH FIRST " + Math.max(1, limit) + " ROWS ONLY";
        Object[] parameters = child.tenantScoped() ? new Object[] { id, TenantContext.requireTenantId() } : new Object[] { id };
        return jdbcTemplate.query(sql, (row, index) -> Map.entry(row.getString(1), UUID.fromString(row.getString(2))), parameters);
    }

    public boolean anyWithStatus(BResourceDefinition definition, int docstatus) {
        String table = sqlDialect.tableName(definition.tableName());
        return !jdbcTemplate.queryForList("SELECT 1 FROM " + table + " WHERE docstatus = ? FETCH FIRST 1 ROWS ONLY",
                Integer.class, docstatus).isEmpty();
    }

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
        if (!DocumentRows.isColumn(field)) {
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
            childRows.delete(definition, id);
        }

        StringBuilder sql = new StringBuilder("DELETE FROM ")
                .append(sqlDialect.tableName(definition.tableName()))
                .append(" WHERE name = ?");
        List<Object> parameters = new ArrayList<>(List.of(name));
        appendTenantPredicate(definition, sql, parameters);
        jdbcTemplate.update(sql.toString(), parameters.toArray());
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
            if (DocumentRows.isColumn(field)) {
                assignments.add(field.fieldname() + " = ?");
                parameters.add(rows.read(resource, field));
                jsonbPayload.remove(field.fieldname());
            } else if (field.fieldtype() == BFieldType.TABLE) {
                jsonbPayload.remove(field.fieldname());
            }
        }
        assignments.add("additional_data = " + sqlDialect.jsonParameter());
        parameters.add(rows.json(jsonbPayload));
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

    private String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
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
            if (!sql.toLowerCase(Locale.ROOT).contains("tenant_id")) {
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
     * A user-written read-only query ({@code SELECT} or {@code WITH}) kept to the current workspace, as
     * {@link #sql} does: it must select {@code tenant_id}. Each row goes to {@code rows} as it arrives; {@code limit}
     * above 0 reads one page from {@code offset}. For SQL reports. Rows keep their {@code tenant_id} column.
     */
    public void tenantQuery(String sql, List<?> parameters, long offset, int limit, int timeoutSeconds, int fetchSize,
            RowCallbackHandler rows) {
        Objects.requireNonNull(sql, "sql must not be null");
        ReadOnlySql.requireReadOnly(sql);
        if (!sql.toLowerCase(Locale.ROOT).contains("tenant_id")) {
            throw new BaobabValidationException("The SQL must select tenant_id, so only this workspace's rows are read.");
        }
        List<Object> all = new ArrayList<>(parameters);
        all.add(TenantContext.requireTenantId());
        String query = "SELECT * FROM (" + stripTrailingSemicolon(sql) + "\n) baobab_raw WHERE tenant_id = ?"
                + (limit > 0 ? " LIMIT " + limit + " OFFSET " + Math.max(0, offset) : "");
        readOnlyQuery(query, all, timeoutSeconds, fetchSize, rows);
    }

    /** How many rows {@link #tenantQuery} would read across every page. */
    public long tenantQueryCount(String sql, List<?> parameters, int timeoutSeconds) {
        ReadOnlySql.requireReadOnly(sql);
        if (!sql.toLowerCase(Locale.ROOT).contains("tenant_id")) {
            throw new BaobabValidationException("The SQL must select tenant_id, so only this workspace's rows are read.");
        }
        List<Object> all = new ArrayList<>(parameters);
        all.add(TenantContext.requireTenantId());
        long[] count = {0};
        readOnlyQuery("SELECT COUNT(*) FROM (" + stripTrailingSemicolon(sql) + "\n) baobab_raw WHERE tenant_id = ?", all,
                timeoutSeconds, 0, rs -> count[0] = rs.getLong(1));
        return count[0];
    }

    /**
     * Checks a planned or user-written read the way the database would run it, without running it: names, types and
     * functions are resolved, so a mistake shows when it is saved rather than when someone opens it.
     */
    public void explain(String sql, List<?> parameters, int timeoutSeconds) {
        Objects.requireNonNull(sql, "sql must not be null");
        ReadOnlySql.requireReadOnly(sql);
        readOnlyQuery("EXPLAIN " + stripTrailingSemicolon(sql), parameters, timeoutSeconds, 0, rs -> { });
    }

    /** {@link #explain} for a {@link #tenantQuery}. */
    public void tenantExplain(String sql, List<?> parameters, int timeoutSeconds) {
        if (!sql.toLowerCase(Locale.ROOT).contains("tenant_id")) {
            throw new BaobabValidationException("The SQL must select tenant_id, so only this workspace's rows are read.");
        }
        ReadOnlySql.requireReadOnly(sql);
        List<Object> all = new ArrayList<>(parameters);
        all.add(TenantContext.requireTenantId());
        explain("SELECT * FROM (" + stripTrailingSemicolon(sql) + "\n) baobab_raw WHERE tenant_id = ?", all, timeoutSeconds);
    }

    private static String stripTrailingSemicolon(String sql) {
        String trimmed = sql.strip();
        return trimmed.endsWith(";") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    /**
     * Runs a read-only statement and hands each row to {@code rows} as it arrives, within {@code timeoutSeconds}.
     * A {@code fetchSize} above 0 reads that many rows at a time, so a large result is never held in memory. Nothing
     * the statement does can last, as with {@link #sql}. For planned queries such as {@code Baobab.query(...)}: the
     * SQL must come from a planner, never from a request.
     */
    public void readOnlyQuery(String sql, List<?> parameters, int timeoutSeconds, int fetchSize,
            RowCallbackHandler rows) {
        requireJdbcTemplate();
        readOnly(() -> {
            jdbcTemplate.query(connection -> {
                var statement = connection.prepareStatement(sql);
                statement.setQueryTimeout(Math.max(1, timeoutSeconds));
                if (fetchSize > 0) statement.setFetchSize(fetchSize);
                for (int i = 0; i < parameters.size(); i++) statement.setObject(i + 1, sqlDialect.jdbcValue(parameters.get(i)));
                return statement;
            }, rows);
            return null;
        });
    }

    /**
     * Runs a raw read so that nothing it does can last: in its own transaction, or a savepoint
     * inside the caller's, which is always rolled back. PostgreSQL also refuses writes outright.
     */
    private <T> T readOnly(Supplier<T> read) {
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

    private boolean isJsonbBackedField(BFieldDefinition field) {
        return !DocumentRows.isColumn(field) && field.fieldtype() != BFieldType.TABLE;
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

    BResourceRegistry metadata() {
        if (resourceRegistry != null) {
            return resourceRegistry;
        }
        return Baobab.meta();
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
