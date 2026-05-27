package com.baobab.core.domain;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Framework-owned runtime contract shared by all Baobab resources.
 *
 * <p>This class intentionally carries only system-level concerns that every
 * document must share across modules: stable identity, tenant ownership, audit
 * metadata, lifecycle state, and dynamic JSONB-backed field storage. It should
 * remain small and stable so generated or developer-owned resource classes can
 * safely build on top of it without inheriting unrelated framework behavior.</p>
 */
@Getter
@Setter
@ToString
@NoArgsConstructor
public class BaseBResource {

    private UUID id;
    private String name;
    private String tenantId;
    private String owner;
    private Instant createdAt;
    private Instant modifiedAt;
    private Integer docstatus = 0;
    private final Map<String, Object> additionalData = new LinkedHashMap<>();

    public Object getDynamicValue(String key) {
        return additionalData.get(key);
    }

    public void setDynamicValue(String key, Object value) {
        Objects.requireNonNull(key, "key must not be null");
        additionalData.put(key, value);
    }

    public void setAdditionalData(Map<String, Object> values) {
        additionalData.clear();
        if (values != null) {
            additionalData.putAll(values);
        }
    }
}
