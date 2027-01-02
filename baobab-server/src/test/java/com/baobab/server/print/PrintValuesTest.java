package com.baobab.server.print;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.node.JsonNodeFactory;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PrintValuesTest {

    @Test
    void aCurrencyPrintsWithItsFixedCodeOrTheCodeAnotherFieldHolds() {
        var fixed = JsonNodeFactory.instance.objectNode().put("options", "USD");
        var fromField = JsonNodeFactory.instance.objectNode().put("options", "currency");
        assertThat(PrintModel.currencyCode(fixed, Map.of())).isEqualTo("USD");
        assertThat(PrintModel.currencyCode(fromField, Map.of("currency", "zar"))).isEqualTo("ZAR");
        assertThat(PrintModel.currencyCode(fromField, Map.of())).isEmpty();
    }

    @Test
    void aDurationPrintsShort() {
        assertThat(PrintModel.format("duration", 5_400, Map.of())).isEqualTo("1h 30m");
    }
}
