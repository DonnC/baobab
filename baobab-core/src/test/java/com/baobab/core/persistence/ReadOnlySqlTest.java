package com.baobab.core.persistence;

import com.baobab.core.exception.BaobabValidationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReadOnlySqlTest {

    @Test
    void ordinaryReportsPass() {
        for (String sql : new String[] {
                "SELECT status, COUNT(*) FROM tabTask GROUP BY status;",
                "  with open AS (SELECT * FROM tabTask WHERE status = ?) SELECT name, comment, updated_on FROM open",
                "SELECT name FROM tabTask WHERE subject = 'Please delete it' -- update later",
                "SELECT \"update\" FROM tabTask /* insert */",
                "SELECT $$DELETE FROM x$$ AS text, offset_days FROM tabTask OFFSET 5"}) {
            assertThatCode(() -> ReadOnlySql.requireReadOnly(sql)).as(sql).doesNotThrowAnyException();
        }
    }

    @Test
    void anythingThatCouldChangeDataIsRefused() {
        for (String sql : new String[] {
                "DELETE FROM tabTask",
                "SELECT 1; DROP TABLE tabTask",
                "WITH gone AS (DELETE FROM tabTask RETURNING name) SELECT * FROM gone",
                "SELECT * FROM FINAL TABLE (INSERT INTO tabTask(name) VALUES ('x'))",
                "SELECT * FROM tabTask FOR UPDATE",
                "SELECT 1 /* ; */ ; TRUNCATE tabTask",
                // PostgreSQL ends the string at \' here; a check that reads it as quoted would miss the second statement.
                "SELECT E'\\'' AS a; ALTER ROLE current_user PASSWORD 'x'; SELECT ''",
                "SELECT name FROM tabTask WHERE subject = 'a; b'"}) {
            assertThatThrownBy(() -> ReadOnlySql.requireReadOnly(sql)).as(sql)
                    .isInstanceOf(BaobabValidationException.class);
        }
    }
}
