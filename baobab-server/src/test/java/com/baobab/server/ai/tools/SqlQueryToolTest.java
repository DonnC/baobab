package com.baobab.server.ai.tools;

import com.baobab.core.exception.BaobabValidationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Only one read-only statement gets through, whatever the read-only connection would also stop. */
class SqlQueryToolTest {
    @Test
    void readsPass() {
        assertThat(SqlQueryTool.check(" SELECT name FROM \"tabTask\" WHERE status = 'Open'; ")).isEqualTo("SELECT name FROM \"tabTask\" WHERE status = 'Open'");
        assertThat(SqlQueryTool.check("with t as (select 1) select * from t")).startsWith("with");
        assertThat(SqlQueryTool.check("select 'drop; update' as words")).contains("drop; update");
    }

    @Test
    void writesAndTricksAreRefused() {
        for (String sql : new String[]{"update \"tabTask\" set status='x'", "select 1; drop table x", "delete from x",
                "with x as (delete from t returning *) select * from x", "select 1 -- comment", "select /* x */ 1",
                "select pg_sleep(1); select 1", "call something()", "select * into newtable from t2 for update"}) {
            assertThatThrownBy(() -> SqlQueryTool.check(sql)).as(sql).isInstanceOf(BaobabValidationException.class);
        }
    }

    @Test
    void neverOnH2OrWithoutItsOwnConnection() {
        assertThat(SqlQueryTool.connection("", "", "")).isNull();
        assertThat(SqlQueryTool.connection("jdbc:h2:mem:x", "sa", "")).isNull();
        assertThat(SqlQueryTool.connection(" JDBC:H2:file:/tmp/x", "sa", "")).isNull();
        assertThat(SqlQueryTool.connection("jdbc:postgresql://localhost/baobab", "reader", "x")).isNotNull();
    }
}
