package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUuidUtils;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.baobab.core.utils.BaobabTextUtils.toCamelCase;

/** The rows of a document's table fields. A save writes only the rows that were added, changed or removed. */
final class ChildRows {

    private final BaobabDB db;
    private final JdbcTemplate jdbcTemplate;
    private final BaobabSqlDialect sqlDialect;
    private final DocumentRows rows;
    private final ObjectMapper objectMapper;

    ChildRows(BaobabDB db, JdbcTemplate jdbcTemplate, BaobabSqlDialect sqlDialect, DocumentRows rows, ObjectMapper objectMapper) {
        this.db = db;
        this.jdbcTemplate = jdbcTemplate;
        this.sqlDialect = sqlDialect;
        this.rows = rows;
        this.objectMapper = objectMapper;
    }

    @SuppressWarnings("unchecked")
    int save(BResourceDefinition definition, BaobabDocument resource) {
        int statementCount = 0;
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldtype() == BFieldType.TABLE) {
                String childResourceType = field.options();
                if (childResourceType == null)
                    continue;
                BResourceDefinition childDef = db.metadata().getRequired(childResourceType);

                BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(resource);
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
                            (resultSet, rowNum) -> new StoredChildRow(rows.raw(resultSet)),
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
                        Values values = values(childDef, child);
                        if (existing.matches(values.columns(), values.additionalData(), objectMapper)) {
                            existing.keepHistory(child);
                        } else {
                            child.setModifiedBy(resource.getModifiedBy() != null ? resource.getModifiedBy() : child.getModifiedBy());
                            child.setVersion(existing.nextVersion());
                            toUpdate.add(child);
                        }
                    }

                    if (!toDelete.isEmpty())
                        statementCount += remove(childDef, List.copyOf(toDelete));
                    if (!toUpdate.isEmpty())
                        statementCount += update(childDef, toUpdate);
                    if (!toInsert.isEmpty())
                        statementCount += insert(childDef, toInsert);
                }
            }
        }
        return statementCount;
    }

    private int insert(BResourceDefinition def, List<BaobabDocument> docs) {
        if (docs.isEmpty()) {
            return 0;
        }
        PreparedInsertStatement template = db.prepareInsert(def, docs.get(0));
        jdbcTemplate.batchUpdate(template.sql(), docs, docs.size(), (preparedStatement, doc) -> {
            PreparedInsertStatement statement = db.prepareInsert(def, doc);
            for (int index = 0; index < statement.parameters().size(); index++) {
                preparedStatement.setObject(index + 1, statement.parameters().get(index));
            }
        });
        return 1;
    }

    private int update(BResourceDefinition def, List<BaobabDocument> docs) {
        if (docs.isEmpty()) {
            return 0;
        }
        List<String> assignments = new ArrayList<>(List.of("modified_at = ?", "created_by = ?", "modified_by = ?", "version = ?"));
        values(def, docs.get(0)).columns().keySet().forEach(column -> assignments.add(column + " = ?"));
        assignments.add("additional_data = " + sqlDialect.jsonParameter());
        String sql = "UPDATE " + sqlDialect.tableName(def.tableName()) + " SET " + String.join(", ", assignments)
                + " WHERE id = ?" + (def.tenantScoped() ? " AND tenant_id = ?" : "");

        jdbcTemplate.batchUpdate(sql, docs, docs.size(), (preparedStatement, doc) -> {
            int index = 1;
            preparedStatement.setObject(index++, sqlDialect.jdbcValue(doc.getModifiedAt()));
            preparedStatement.setObject(index++, doc.getCreatedBy());
            preparedStatement.setObject(index++, doc.getModifiedBy());
            preparedStatement.setObject(index++, doc.getVersion());
            Values values = values(def, doc);
            for (Object value : values.columns().values()) {
                preparedStatement.setObject(index++, sqlDialect.jdbcValue(value));
            }
            preparedStatement.setObject(index++, rows.json(values.additionalData()));
            preparedStatement.setObject(index++, doc.getId());
            if (def.tenantScoped()) {
                preparedStatement.setObject(index, TenantContext.requireTenantId());
            }
        });
        return 1;
    }

    /** What a save writes for a child row, apart from its history; the same columns in the same order for every row. */
    private record Values(Map<String, Object> columns, Map<String, Object> additionalData) {}

    private Values values(BResourceDefinition definition, BaobabDocument child) {
        Map<String, Object> columns = new LinkedHashMap<>();
        columns.put("owner", child.getOwner());
        columns.put("docstatus", child.getDocstatus());
        Map<String, Object> additionalData = new LinkedHashMap<>(child.getAdditionalData());
        for (String relation : List.of(BaobabConstants.RelationFields.PARENT_ID, BaobabConstants.RelationFields.PARENTTYPE,
                BaobabConstants.RelationFields.PARENTFIELD, BaobabConstants.RelationFields.IDX)) {
            columns.put(relation, additionalData.remove(relation));
        }
        for (BFieldDefinition field : definition.fields()) {
            if (DocumentRows.isColumn(field)) {
                columns.put(field.fieldname(), rows.read(child, field));
                additionalData.remove(field.fieldname());
            }
        }
        return new Values(columns, additionalData);
    }

    private int remove(BResourceDefinition def, List<UUID> ids) {
        String placeholders = String.join(", ", Collections.nCopies(ids.size(), "?"));
        jdbcTemplate.update("DELETE FROM " + sqlDialect.tableName(def.tableName()) + " WHERE id IN (" + placeholders + ")",
                ids.toArray());
        return 1;
    }

    // Child rows reference their parent polymorphically, so no foreign key removes them.
    void delete(BResourceDefinition parent, UUID parentId) {
        for (BFieldDefinition field : parent.fields()) {
            if (field.fieldtype() != BFieldType.TABLE || field.options() == null) {
                continue;
            }
            BResourceDefinition childDef = db.metadata().getRequired(field.options());
            String scope = " WHERE parent_id = ? AND parenttype = ? AND parentfield = ?";
            Object[] parameters = { parentId, parent.resourceName(), field.fieldname() };
            for (UUID childId : jdbcTemplate.query("SELECT id FROM " + sqlDialect.tableName(childDef.tableName()) + scope,
                    (resultSet, rowNum) -> BaobabUuidUtils.toUuid(resultSet.getObject("id")), parameters)) {
                delete(childDef, childId);
            }
            jdbcTemplate.update("DELETE FROM " + sqlDialect.tableName(childDef.tableName()) + scope, parameters);
        }
    }
}
