package com.baobab.core.persistence;

import com.baobab.core.utils.BaobabJsonUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class H2JsonFunctionsTest {
    @BeforeAll
    static void mapper() { new BaobabJsonUtils(JsonMapper.builderWithJackson2Defaults().build()); }

    @Test
    void readsOneFieldLikePostgresqlTextOperator() {
        assertThat(H2JsonFunctions.text("{\"tags\":\"documentType=Task\",\"n\":3}", "tags")).isEqualTo("documentType=Task");
        assertThat(H2JsonFunctions.text("{\"n\":3}", "n")).isEqualTo("3");
        assertThat(H2JsonFunctions.text("{\"o\":{\"a\":1}}", "o")).isEqualTo("{\"a\":1}");
        assertThat(H2JsonFunctions.text("{\"n\":3}", "missing")).isNull();
        assertThat(H2JsonFunctions.text("not json", "n")).isNull();
        assertThat(H2JsonFunctions.text(null, "n")).isNull();
    }

    @Test
    void filtersOnJsonFieldsWorkInH2() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:json-functions")) {
            BaobabSqlDialect.H2.prepare(connection);
            BaobabSqlDialect.H2.prepare(connection); // safe to repeat
            try (var statement = connection.createStatement()) {
                statement.execute("CREATE TABLE t (additional_data CLOB)");
                statement.execute("INSERT INTO t VALUES ('{\"tags\":\"documentType=Task\"}'), ('{\"tags\":\"other\"}')");
                var result = statement.executeQuery("SELECT COUNT(*) FROM t WHERE LOWER("
                        + BaobabSqlDialect.H2.jsonTextExpression(null, "tags") + ") LIKE '%task%'");
                result.next();
                assertThat(result.getInt(1)).isEqualTo(1);
            }
        }
    }
}
