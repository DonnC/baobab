package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.core.utils.BaobabTimeUtils;
import com.baobab.core.utils.BaobabUuidUtils;
import java.sql.Clob;
import java.sql.Date;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.baobab.core.utils.BaobabTextUtils.toCamelCase;

/** Turns database rows into documents and document fields into column values. */
final class DocumentRows {

    private final ObjectMapper objectMapper;

    DocumentRows(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    BaobabDocument document(ResultSet resultSet, int rowNum, BResourceDefinition definition) throws SQLException {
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
            if (isColumn(field)) {
                additionalData.put(field.fieldname(), columnValue(resultSet.getObject(field.fieldname())));
            }
        }
        additionalData.putAll(readAdditionalData(resultSet.getObject("additional_data")));
        resource.setData(additionalData);
        return resource;
    }

    Map<String, Object> projection(ResultSet resultSet, BResourceDefinition definition) throws SQLException {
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
            if (isColumn(field)) {
                projection.put(field.fieldname(), columnValue(resultSet.getObject(field.fieldname())));
            }
        }
        projection.putAll(readAdditionalData(resultSet.getObject("additional_data")));
        return projection;
    }

    Map<String, Object> raw(ResultSet resultSet) throws SQLException {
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

    /**
     * H2 returns long text columns as CLOBs; read them as text so they map like PostgreSQL's strings. A date column
     * comes back as a calendar date ({@code 2026-12-01}), never as a midnight timestamp that a time zone shifts to the
     * day before.
     */
    private static Object columnValue(Object value) throws SQLException {
        if (value instanceof Date date) return date.toLocalDate();
        return value instanceof Clob ? BaobabJsonUtils.columnText(value) : value;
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
        } catch (JacksonException e) {
            throw new BaobabPersistenceException("Failed to deserialize additional_data", e);
        }
    }

    String json(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new BaobabPersistenceException("Failed to serialize additional_data", e);
        }
    }

    Object read(BaobabDocument resource, BFieldDefinition field) {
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
        // A Yes/No column is boolean: forms and REST often send 1 or 0, which PostgreSQL refuses for it (H2 converts).
        if (field.fieldtype() == BFieldType.BOOLEAN && value instanceof Number number) return number.doubleValue() != 0;
        return value instanceof String textValue ? typed(field, textValue) : value;
    }

    /**
     * Text sent for a typed column, as forms and REST send it, becomes that type before it is bound, the same way
     * filter values do. PostgreSQL refuses a text parameter for a date, number or boolean column; H2 converts it
     * silently, which hid this. Links are handled before this.
     */
    static Object typed(BFieldDefinition field, String text) {
        if (text.isBlank() || field.fieldtype() == BFieldType.LINK) return text; // blank typed values were made null above
        return FilterValues.fromText(field, text, null);
    }

    @SuppressWarnings("unchecked")
    <V> V convert(Object value, Class<V> valueType) {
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

    static boolean isColumn(BFieldDefinition field) {
        return field.storage() == FieldStorage.PHYSICAL
                || field.storage() == FieldStorage.SYSTEM;
    }
}
