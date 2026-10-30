package com.baobab.core.utils;

import com.baobab.core.exception.BaobabPersistenceException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import org.postgresql.util.PGobject;

import java.sql.Clob;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Map;

@Component
@Slf4j
public class BaobabJsonUtils {

    private static ObjectMapper mapper;

    public BaobabJsonUtils(ObjectMapper objectMapper) {
        BaobabJsonUtils.mapper = objectMapper;
    }

    /** Text of a JSON column as H2 (CLOB or string) or PostgreSQL (PGobject) returns it; null stays null. */
    public static String columnText(Object value) throws SQLException {
        if (value == null) {
            return null;
        }
        if (value instanceof PGobject pgObject) {
            return pgObject.getValue();
        }
        if (value instanceof Clob clob) {
            return clob.getSubString(1, (int) clob.length());
        }
        return value.toString();
    }

    public static String toJson(Object obj) {
        if (obj == null)
            return null;
        try {
            return mapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize object to JSON", e);
            throw new BaobabPersistenceException("JSON serialization error", e);
        }
    }

    public static Map<String, Object> toMap(String json) {
        if (json == null || json.isBlank())
            return Collections.emptyMap();
        try {
            return mapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            log.error("Failed to parse JSON string to Map", e);
            throw new BaobabPersistenceException("JSON deserialization error", e);
        }
    }

    public static <T> T fromJson(String json, Class<T> clazz) {
        if (json == null || json.isBlank())
            return null;
        try {
            return mapper.readValue(json, clazz);
        } catch (Exception e) {
            log.error("Failed to parse JSON string to class {}", clazz.getSimpleName(), e);
            throw new BaobabPersistenceException("JSON deserialization error", e);
        }
    }
}
