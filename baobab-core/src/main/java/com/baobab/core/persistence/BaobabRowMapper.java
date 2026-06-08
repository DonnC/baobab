package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.utils.BaobabConstants;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.jdbc.core.RowMapper;
import org.postgresql.util.PGobject;

import java.sql.Clob;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;

public class BaobabRowMapper<T extends BaobabDocument> implements RowMapper<T> {

    private final Class<T> targetClass;
    private final ObjectMapper objectMapper;
    private final BaobabMetrics metrics;

    public BaobabRowMapper(Class<T> targetClass, ObjectMapper objectMapper) {
        this(targetClass, objectMapper, null);
    }

    public BaobabRowMapper(Class<T> targetClass, ObjectMapper objectMapper, BaobabMetrics metrics) {
        this.targetClass = targetClass;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    @Override
    public T mapRow(ResultSet rs, int rowNum) throws SQLException {
        long startedAt = System.nanoTime();
        try {
            T instance = targetClass.getDeclaredConstructor().newInstance();
            instance.setResourceType(targetClass.getSimpleName());

            instance.setId(readUuid(rs.getObject("id")));
            instance.setTenantId(rs.getString("tenant_id"));
            instance.setName(rs.getString("name"));
            instance.setOwner(rs.getString("owner"));
            instance.setDocstatus(rs.getInt("docstatus"));

            Object createdAt = rs.getObject("created_at");
            if (createdAt != null) {
                instance.setCreatedAt(readInstant(createdAt));
            }
            Object modifiedAt = rs.getObject("modified_at");
            if (modifiedAt != null) {
                instance.setModifiedAt(readInstant(modifiedAt));
            }

            BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(instance);
            ResultSetMetaData metaData = rs.getMetaData();
            int columnCount = metaData.getColumnCount();

            for (int i = 1; i <= columnCount; i++) {
                String columnName = metaData.getColumnName(i).toLowerCase();

                if (columnName.equals("id") || columnName.equals("tenant_id") ||
                        columnName.equals("additional_data") || columnName.equals("name") ||
                        columnName.equals("owner") || columnName.equals("docstatus") ||
                        columnName.equals("created_at") || columnName.equals("modified_at")) {
                    continue;
                }

                Object value = rs.getObject(i);
                String propertyName = convertSnakeToCamel(columnName);
                if (wrapper.isWritableProperty(propertyName)) {
                    wrapper.setPropertyValue(propertyName, value);
                }
            }

            instance.setData(readAdditionalData(rs.getObject("additional_data")));
            if (metrics != null) {
                metrics.recordTimer(
                        BaobabConstants.Metrics.ROW_MORPH,
                        java.time.Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                        java.util.Map.of("documentClass", targetClass.getSimpleName()));
            }

            return instance;

        } catch (Exception e) {
            throw new SQLException("Failed to morph ResultSet into Baobab POJO: " + targetClass.getSimpleName(), e);
        }
    }

    private String convertSnakeToCamel(String s) {
        StringBuilder sb = new StringBuilder();
        boolean nextUpper = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '_') {
                nextUpper = true;
            } else {
                if (nextUpper) {
                    sb.append(Character.toUpperCase(c));
                    nextUpper = false;
                } else {
                    sb.append(c);
                }
            }
        }
        return sb.toString();
    }

    private UUID readUuid(Object value) {
        if (value instanceof UUID uuid)
            return uuid;
        return value == null ? null : UUID.fromString(value.toString());
    }

    private Instant readInstant(Object value) {
        if (value instanceof Instant instant)
            return instant;
        if (value instanceof java.time.OffsetDateTime odt)
            return odt.toInstant();
        if (value instanceof java.sql.Timestamp ts)
            return ts.toInstant();
        return value == null ? null : Instant.parse(value.toString());
    }

    private Map<String, Object> readAdditionalData(Object value) throws SQLException {
        if (value == null) {
            return Collections.emptyMap();
        }
        String json;
        if (value instanceof PGobject pgobject) {
            json = pgobject.getValue();
        } else if (value instanceof Clob clob) {
            json = clob.getSubString(1, (int) clob.length());
        } else {
            json = value.toString();
        }

        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception exception) {
            throw new SQLException("Failed to deserialize additional_data for " + targetClass.getSimpleName(),
                    exception);
        }
    }
}
