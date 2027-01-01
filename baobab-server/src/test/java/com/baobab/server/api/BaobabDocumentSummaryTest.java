package com.baobab.server.api;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabDocumentSummaryTest {

    @Test
    void listsOnlyVisibleTypesAndMarksTableRowsAsChildren() {
        BResourceDefinition order = definition("Order", new BFieldDefinition("f1", "lines", "Lines", BFieldType.TABLE,
                FieldStorage.PHYSICAL, false, null, false, false, "OrderLine"));
        BResourceDefinition line = definition("OrderLine", new BFieldDefinition("f2", "item", "Item", BFieldType.DATA,
                FieldStorage.PHYSICAL, false, null, false, true, null));
        BResourceDefinition secret = definition("Payroll", new BFieldDefinition("f3", "amount", "Amount", BFieldType.DATA,
                FieldStorage.PHYSICAL, false, null, false, true, null));

        List<BaobabDocumentSummary> summaries = BaobabDocumentSummary.of(List.of(order, line, secret), Set.of("Order", "OrderLine"));

        assertThat(summaries).extracting(BaobabDocumentSummary::resourceName).containsExactly("Order", "OrderLine");
        assertThat(summaries).extracting(BaobabDocumentSummary::child).containsExactly(false, true);
        assertThat(summaries.getFirst().module()).isEqualTo("sales");
    }

    private static BResourceDefinition definition(String name, BFieldDefinition field) {
        return new BResourceDefinition(name, name, "sales", "tab" + name, true, "uuid", List.of(field));
    }
}
