package com.baobab.core.persistence;

import java.sql.Date;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class StoredChildRowTest {
    private static final ObjectMapper MAPPER = JsonMapper.builderWithJackson2Defaults().build();

    @Test
    void aValueInAnotherFormIsTheSameValue() {
        UUID id = UUID.randomUUID();
        LocalDateTime local = LocalDateTime.of(2026, 12, 15, 9, 30);
        Instant moment = local.atZone(ZoneId.systemDefault()).toInstant();
        assertThat(StoredChildRow.same(new BigDecimal("10.00"), 10)).isTrue();
        assertThat(StoredChildRow.same(new BigDecimal("10.50"), 10.5d)).isTrue();
        assertThat(StoredChildRow.same(Date.valueOf("2026-12-15"), LocalDate.of(2026, 12, 15))).isTrue();
        assertThat(StoredChildRow.same(Date.valueOf("2026-12-15"), "2026-12-15")).isTrue();
        assertThat(StoredChildRow.same(moment.atOffset(ZoneOffset.UTC), local)).isTrue();
        assertThat(StoredChildRow.same(Timestamp.from(moment), moment.plusNanos(400))).isTrue();
        assertThat(StoredChildRow.same(id, id.toString())).isTrue();
    }

    @Test
    void anythingElseIsAChange() {
        assertThat(StoredChildRow.same(new BigDecimal("10.00"), new BigDecimal("10.01"))).isFalse();
        assertThat(StoredChildRow.same(1, "one")).isFalse();
        assertThat(StoredChildRow.same(null, "")).isFalse();
        assertThat(StoredChildRow.same("x", null)).isFalse();
        assertThat(StoredChildRow.same("a ", "a")).isFalse();
        assertThat(StoredChildRow.same(Date.valueOf("2026-12-15"), "15/12/2026")).isFalse();
        assertThat(StoredChildRow.same(UUID.randomUUID(), "not an id")).isFalse();
    }

    @Test
    void additionalDataIsComparedByMeaning() {
        Map<String, Object> row = new HashMap<>(Map.of("title", "A"));
        row.put("additional_data", new LinkedHashMap<>(Map.of("rate", 1.50, "tags", List.of("a", "b"))));
        StoredChildRow stored = new StoredChildRow(row);

        Map<String, Object> same = new LinkedHashMap<>();
        same.put("tags", List.of("a", "b"));
        same.put("note", null);
        same.put("rate", new BigDecimal("1.5"));
        assertThat(stored.matches(Map.of("title", "A"), same, MAPPER)).isTrue();
        assertThat(stored.matches(Map.of("title", "B"), same, MAPPER)).isFalse();
        same.put("tags", List.of("b", "a"));
        assertThat(stored.matches(Map.of("title", "A"), same, MAPPER)).isFalse();
    }
}
