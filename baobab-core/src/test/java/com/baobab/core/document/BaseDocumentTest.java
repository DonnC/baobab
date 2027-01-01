package com.baobab.core.document;

import com.baobab.core.exception.BaobabValidationException;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabDocumentTest {

    @Test
    void shouldExposeDataMapThroughDocumentContract() {
        // GenericDocument is the concrete, publicly-instantiable BaobabDocument for
        // dynamic use
        GenericDocument document = new GenericDocument();

        document.getData().put("status", "Draft");
        document.getData().put("priority", "High");

        assertThat(document.getData()).containsEntry("status", "Draft");
        assertThat(document.getData()).containsEntry("priority", "High");
    }

    @Test
    void readsAFieldAsTheTypeAskedFor() {
        GenericDocument document = new GenericDocument();
        document.getData().put("balance", "1500.50");
        document.getData().put("opened_on", "2026-12-25");
        document.getData().put("is_frozen", true);
        document.getData().put("count", 3);

        assertThat(document.fieldValue("balance", BigDecimal.class)).isEqualByComparingTo("1500.50");
        assertThat(document.fieldValue("opened_on", LocalDate.class)).isEqualTo(LocalDate.of(2026, 12, 25));
        assertThat(document.fieldValue("is_frozen", Boolean.class)).isTrue();
        assertThat(document.fieldValue("count", String.class)).isEqualTo("3");
        assertThat(document.fieldValue("missing", String.class)).isNull();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> document.fieldValue("opened_on", Integer.class))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("opened_on");
    }
}
