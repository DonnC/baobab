package com.baobab.core.persistence;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.document.GenericDocument;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PostgresTableNamesTest {
    @Test void quotesMixedCaseTablesForPostgresButPreservesH2Folding() {
        var definition = new BResourceDefinition("Task", "Task", "task", "tabTask", true, "UUID", List.of());
        var postgres = new BaobabListQueryPlanner(BaobabSqlDialect.POSTGRESQL);
        assertThat(postgres.planListQuery(definition, List.of(), 10, 0, "default").sql()).contains("FROM \"tabTask\"");
        var document = new GenericDocument();
        assertThat(new BaobabDB(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), postgres).prepareInsert(definition, document).sql()).startsWith("INSERT INTO \"tabTask\"");
        var h2 = new BaobabListQueryPlanner(BaobabSqlDialect.H2);
        assertThat(h2.planListQuery(definition, List.of(), 10, 0, "default").sql()).contains("FROM tabTask");
    }
    @Test void preparesPostgresJsonbAndTimestampBindingsWithoutChangingH2() {
        var definition = new BResourceDefinition("Task", "Task", "task", "tabTask", true, "UUID", List.of());
        var document = new GenericDocument();
        var instant = java.time.Instant.parse("2026-10-03T00:00:00Z");
        document.setCreatedAt(instant); document.setModifiedAt(instant);
        var postgres = new BaobabDB(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), new BaobabListQueryPlanner(BaobabSqlDialect.POSTGRESQL)).prepareInsert(definition, document);
        assertThat(postgres.sql()).contains("CAST(? AS jsonb)");
        assertThat(postgres.parameters().get(4)).isEqualTo(instant.atOffset(java.time.ZoneOffset.UTC));
        var h2 = new BaobabDB(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), new BaobabListQueryPlanner(BaobabSqlDialect.H2)).prepareInsert(definition, document);
        assertThat(h2.sql()).doesNotContain("CAST(? AS jsonb)");
        assertThat(h2.parameters().get(4)).isEqualTo(instant);
    }
}
