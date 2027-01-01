package com.baobab.core.batch;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.utils.BaobabJsonUtils;
import java.util.Map;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A batch's filters survive being stored as job arguments, with their value types. */
class BatchFiltersTest {

    @Test
    void filtersComeBackWithTheirTypes() {
        UUID id = UUID.randomUUID();
        Instant at = Instant.parse("2026-12-28T10:15:30Z");
        List<FilterCriterion> filters = List.of(
                new FilterCriterion("status", SqlFilterOperator.EQ, "Open"),
                new FilterCriterion("id", SqlFilterOperator.GT, id),
                new FilterCriterion("modified_at", SqlFilterOperator.GTE, at),
                new FilterCriterion("due", SqlFilterOperator.LT, LocalDate.of(2027, 1, 31)),
                new FilterCriterion("amount", SqlFilterOperator.GT, new BigDecimal("10000.50")),
                new FilterCriterion("branch", SqlFilterOperator.IN, List.of("HRE", "BYO")),
                FilterCriterion.anyOf(List.of(new FilterCriterion("priority", SqlFilterOperator.EQ, "High")),
                        List.of(new FilterCriterion("owner", SqlFilterOperator.EQ, "a@example.org"))));
        Object stored = BaobabJsonUtils.toMap(BaobabJsonUtils.toJson(Map.of("f", BatchFilters.write(filters)))).get("f");
        assertThat(BatchFilters.read(stored)).isEqualTo(filters);
    }
}
