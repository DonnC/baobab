package com.baobab.core.utils;

import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Type;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.core.util.Separators;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import org.postgresql.util.PGobject;

import java.sql.Clob;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

@Component
@Slf4j
public class BaobabJsonUtils {

    /** Spring replaces it with the configured mapper; tools that run without Spring, such as the CLI, use Jackson's defaults. */
    private static ObjectMapper mapper = JsonMapper.shared();
    private final ObjectMapper configuredMapper;
    private final ObjectMapper losslessMapper;

    public BaobabJsonUtils(ObjectMapper objectMapper) {
        BaobabJsonUtils.mapper = objectMapper;
        this.configuredMapper = objectMapper;
        // Snapshot/import JSON must preserve explicit nulls and decimal precision without mutating HTTP JSON.
        this.losslessMapper = objectMapper.rebuild()
                .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.ALWAYS)
                        .withContentInclusion(JsonInclude.Include.ALWAYS))
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .build();
    }

    /** Reusable bounded JSON for args, checkpoints and small results. */
    public String writeBounded(Object value, int maxBytes) {
        try {
            if (maxBytes < 1) throw new BaobabValidationException("JSON byte limit must be positive");
            var output = new ByteArrayOutputStream(Math.min(1024, maxBytes)) {
                private void check(int length) { if ((long) count + length > maxBytes) throw new BaobabValidationException("JSON exceeds " + maxBytes + " bytes; store large values in a File or app record"); }
                @Override public synchronized void write(int value) { check(1); super.write(value); }
                @Override public synchronized void write(byte[] bytes, int offset, int length) { check(length); super.write(bytes, offset, length); }
            };
            losslessMapper.writeValue(output, value);
            return output.toString(StandardCharsets.UTF_8);
        } catch (JacksonException error) { throw new BaobabPersistenceException("JSON serialization error", error); }
    }
    public String writeSnapshot(Object value) {
        try { return losslessMapper.writeValueAsString(value); }
        catch (JacksonException error) { throw new BaobabPersistenceException("JSON serialization error", error); }
    }
    public <T> T read(String value, TypeReference<T> type) {
        return readWith(configuredMapper, value, type);
    }
    public <T> T readSnapshot(String value, TypeReference<T> type) {
        return readWith(losslessMapper, value, type);
    }
    private <T> T readWith(ObjectMapper reader, String value, TypeReference<T> type) {
        try { return reader.readValue(value, type); }
        catch (JacksonException error) { throw new BaobabPersistenceException("JSON deserialization error", error); }
    }
    public <T> T read(String value, Class<T> type) {
        try { return configuredMapper.readValue(value, type); }
        catch (JacksonException error) { throw new BaobabPersistenceException("JSON deserialization error", error); }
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
        } catch (JacksonException e) {
            log.error("Failed to serialize object to JSON", e);
            throw new BaobabPersistenceException("JSON serialization error", e);
        }
    }

    /**
     * How Baobab writes JSON files kept in an app's source (definitions, forms, customizations): {@code "key": value},
     * one item per line, two spaces, {@code \n} line endings on every system, and a final newline. Saving a file
     * unchanged gives the same bytes, so version control shows only real changes.
     */
    public static String toFileJson(Object value) {
        try {
            return mapper.writer().with(filePrinter()).writeValueAsString(value) + "\n";
        } catch (JacksonException e) {
            throw new BaobabPersistenceException("JSON serialization error", e);
        }
    }

    /** Writes {@code value} to {@code path} as {@link #toFileJson(Object)} does. */
    public static void writeFile(Path path, Object value) throws IOException {
        Files.writeString(path, toFileJson(value), StandardCharsets.UTF_8);
    }

    private static DefaultPrettyPrinter filePrinter() {
        Separators separators = Separators.createDefaultInstance()
                .withObjectNameValueSpacing(Separators.Spacing.AFTER)
                .withObjectEmptySeparator("")
                .withArrayEmptySeparator("");
        DefaultIndenter indenter = new DefaultIndenter("  ", "\n");
        return new DefaultPrettyPrinter(separators).withObjectIndenter(indenter).withArrayIndenter(indenter);
    }

    /** Indented JSON for people to read, such as an example shown in a form. */
    public static String toPrettyJson(Object obj) {
        if (obj == null)
            return null;
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(obj);
        } catch (JacksonException e) {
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

    /**
     * The JSON list in {@code json}, or null when it is not a JSON list or the shared mapper is not set up yet. Does not
     * log: callers use it to tell a JSON list from plain text.
     */
    public static List<?> listOrNull(String json) {
        if (mapper == null || json == null || json.isBlank()) return null;
        try {
            return mapper.readValue(json, List.class);
        } catch (Exception notAList) {
            return null;
        }
    }

    /**
     * Converts a value to {@code type} with the configured mapper, the same way request JSON is read: "1500.00" to
     * BigDecimal, "2026-12-25" to LocalDate, a map to a record. Null stays null; a value already of that type is returned.
     *
     * @throws IllegalArgumentException when the value cannot become that type
     */
    public static <T> T convert(Object value, Class<T> type) {
        if (value == null) return null;
        if (type.isInstance(value)) return type.cast(value);
        if (type == String.class) return type.cast(value instanceof Enum<?> constant ? constant.name() : String.valueOf(value));
        try {
            return mapper.convertValue(value, type);
        } catch (RuntimeException failure) {
            // The value itself stays out of the message: it may be one the caller is not allowed to see.
            throw new IllegalArgumentException("Cannot read a " + value.getClass().getSimpleName() + " as " + type.getSimpleName());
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

    /**
     * {@code json} read as {@code type}, or empty when it is blank or does not fit, without logging: for values that
     * may have been written by older code, such as cache entries, where a misfit is expected and harmless.
     */
    public static <T> Optional<T> tryFromJson(String json, Class<T> type) {
        if (json == null || json.isBlank()) return Optional.empty();
        try {
            return Optional.ofNullable(mapper.readValue(json, type));
        } catch (Exception misfit) {
            return Optional.empty();
        }
    }

    /** Like {@link #tryFromJson(String, Class)}, for a generic type such as {@code List<Rate>}. */
    public static <T> Optional<T> tryFromJson(String json, Type type) {
        if (json == null || json.isBlank()) return Optional.empty();
        try {
            return Optional.ofNullable(mapper.readValue(json, mapper.getTypeFactory().constructType(type)));
        } catch (Exception misfit) {
            return Optional.empty();
        }
    }
}
