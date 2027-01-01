package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabValidationException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FieldDefaultsTest {

    @Test
    void defaultsThatSuitTheirFieldPass() {
        assertThat(FieldDefaults.problem(field(BFieldType.DATE, "2026-12-31", null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.DATETIME, "2026-12-31T09:00:00", null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.DATETIME, "09:00", null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.INT, 0, null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.INT, "12", null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.FLOAT, "2.5", null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.SELECT, "Open", "Open\nClosed"))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.SELECT, "Anything", null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.DATE, " ", null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.DATA, "Pending", null))).isNull();
    }

    @Test
    void todayAndNowMeanTheMomentARecordIsMade() {
        assertThat(FieldDefaults.problem(field(BFieldType.DATE, "Today", null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.DATETIME, "now", null))).isNull();
        assertThat(FieldDefaults.problem(field(BFieldType.DATE, "Now", null))).contains("or Today");

        String today = LocalDate.now().toString();
        assertThat(FieldDefaults.resolve(field(BFieldType.DATE, " today ", null))).isEqualTo(today);
        assertThat(FieldDefaults.resolve(field(BFieldType.DATETIME, "Today", null)).toString()).endsWith("T00:00");
        assertThat(FieldDefaults.resolve(field(BFieldType.DATETIME, "Now", null)).toString()).contains("T");
        assertThat(FieldDefaults.resolve(field(BFieldType.DATA, "Today", null))).isEqualTo("Today");
        assertThat(FieldDefaults.resolve(field(BFieldType.INT, 3, null))).isEqualTo(3);
    }

    @Test
    void defaultsThatDoNotSuitTheirFieldAreNamed() {
        assertThat(FieldDefaults.problem(field(BFieldType.DATE, "Pending", null))).contains("date field");
        assertThat(FieldDefaults.problem(field(BFieldType.DATETIME, "soon", null))).contains("date and time");
        assertThat(FieldDefaults.problem(field(BFieldType.INT, "2.5", null))).contains("whole-number");
        assertThat(FieldDefaults.problem(field(BFieldType.CURRENCY, "ten", null))).contains("number field");
        assertThat(FieldDefaults.problem(field(BFieldType.SELECT, "Pending", "Open\nClosed")))
                .isEqualTo("it is not one of the options (Open, Closed).");
    }

    @Test
    void aDefinitionWithABadDefaultIsRefused() {
        BResourceDefinition definition = new BResourceDefinition("Issue", "Issue", "stock", "tabIssue", true,
                "UUID", List.of(field(BFieldType.SELECT, "Pending", "Open\nClosed")));
        assertThatThrownBy(() -> FieldDefaults.requireValidDefaults(definition))
                .isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("\"Pending\" does not suit Status");
        assertThatCode(() -> FieldDefaults.requireValidDefaults(new BResourceDefinition("Issue", "Issue", "stock",
                "tabIssue", true, "UUID", List.of(field(BFieldType.SELECT, "Open", "Open\nClosed")))))
                .doesNotThrowAnyException();
    }

    private static BFieldDefinition field(BFieldType type, Object defaultValue, String options) {
        return new BFieldDefinition("status", "status", "Status", type, FieldStorage.PHYSICAL, false,
                defaultValue, false, false, options);
    }
}
