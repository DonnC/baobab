package com.baobab.core.schema;

import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabExtractedSchemaMapperTest {

    @Test
    void aFormBuilderTableThatNamesARowTypeIsARealTable() {
        var contract = new BaobabExtractedSchemaContract("Vault", "Vault", "app", "tabVault",
                true, "UUID", false, true, false, null, false,
                List.of(new BaobabExtractedFieldContract("keys", "keys", "Keys", "JSONTable",
                                false, null, false, false, false, true, "VaultLine"),
                        new BaobabExtractedFieldContract("inline", "inline", "Inline", "JSONTable",
                                false, null, false, false, false, true, null)));
        var definition = new BaobabExtractedSchemaMapper().map(contract);
        assertThat(definition.getRequiredField("keys").fieldtype()).isEqualTo(BFieldType.TABLE);
        assertThat(definition.getRequiredField("inline").fieldtype()).isEqualTo(BFieldType.TEXT);
    }

    @Test
    void currencyPercentAndDurationFromTheFormBuilderKeepTheirOwnTypes() {
        var contract = new BaobabExtractedSchemaContract("Quote", "Quote", "app", "tabQuote",
                true, "UUID", false, true, false, null, false,
                List.of(new BaobabExtractedFieldContract("amount", "amount", "Amount", "Currency",
                                false, null, false, false, false, false, "currency"),
                        new BaobabExtractedFieldContract("discount", "discount", "Discount", "Percent",
                                false, null, false, false, false, false, null),
                        new BaobabExtractedFieldContract("time", "time_on_site", "Time on site", "Duration",
                                false, null, false, false, false, false, null)));
        var definition = new BaobabExtractedSchemaMapper().map(contract);
        assertThat(definition.getRequiredField("amount"))
                .extracting("fieldtype", "options").containsExactly(BFieldType.CURRENCY, "currency");
        assertThat(definition.getRequiredField("discount").fieldtype()).isEqualTo(BFieldType.PERCENT);
        assertThat(definition.getRequiredField("time_on_site").fieldtype()).isEqualTo(BFieldType.DURATION);
        assertThat(BFieldType.DURATION.isNumber()).isTrue();
        assertThat(BFieldType.DURATION.keepsDecimals()).isFalse();
        assertThat(BFieldType.PERCENT.keepsDecimals()).isTrue();
    }

    @Test
    void polymorphicInspectionLinksKeepStringStorageInsteadOfUuidRelationships() {
        var contract = new BaobabExtractedSchemaContract("Evidence", "Evidence", "core", "tabEvidence",
                true, "UUID", false, true, false, null, false,
                List.of(new BaobabExtractedFieldContract("reference", "reference_id", "Record", "Link",
                        false, null, true, false, false, false, "field:reference_type"),
                        new BaobabExtractedFieldContract("customer", "customer", "Customer", "Link",
                        false, null, false, false, false, false, "Customer")));
        var definition = new BaobabExtractedSchemaMapper().map(contract);
        assertThat(definition.getRequiredField("reference_id"))
                .extracting("fieldtype", "storage", "options")
                .containsExactly(BFieldType.DATA, FieldStorage.PHYSICAL, "field:reference_type");
        assertThat(definition.getRequiredField("customer").fieldtype()).isEqualTo(BFieldType.LINK);
    }

    @Test
    void shouldMapExtractedBaobabContractIntoResourceDefinition() {
        BaobabExtractedSchemaContract contract = new BaobabExtractedSchemaContract(
                "Quality Inspection",
                "Quality Inspection",
                "quality",
                "tabQualityInspection",
                true,
                "QI-{#####}",
                true,
                false,
                false,
                null,
                false,
                List.of(
                        new BaobabExtractedFieldContract("title", "title", "Title", "Data", true,
                                null, true, true, false, false, null),
                        new BaobabExtractedFieldContract("website", "website", "Website", "Url", false,
                                null, false, true, false, false, null),
                        new BaobabExtractedFieldContract("customer", "customer", "Customer", "Link", true,
                                null, true, true, false, false, "Customer"),
                        new BaobabExtractedFieldContract("score", "score", "Score", "Float", false,
                                0, false, true, false, false, null),
                        new BaobabExtractedFieldContract("checklist", "checklist", "Checklist", "JSONTable", false,
                                null, false, false, false, false, null),
                        new BaobabExtractedFieldContract("terminal", "terminal", "Terminal", "Html", false,
                                null, false, false, false, true, null),
                        new BaobabExtractedFieldContract("items", "items", "Items", "ChildTable", false,
                                null, false, true, false, false, "Inspection Item"),
                        new BaobabExtractedFieldContract("computed_status", "computed_status", "Computed Status", "Data",
                                false, null, false, false, false, true, null)));

        BResourceDefinition definition = new BaobabExtractedSchemaMapper().map(contract);

        assertThat(definition.resourceName()).isEqualTo("Quality Inspection");
        assertThat(definition.module()).isEqualTo("quality");
        assertThat(definition.tableName()).isEqualTo("tabQualityInspection");
        assertThat(definition.trackChanges()).isTrue();

        assertThat(definition.getRequiredField("title"))
                .extracting("fieldtype", "storage", "required", "indexed", "inListView")
                .containsExactly(BFieldType.DATA, FieldStorage.PHYSICAL, true, true, true);

        assertThat(definition.getRequiredField("website"))
                .extracting("fieldtype", "storage")
                .containsExactly(BFieldType.DATA, FieldStorage.PHYSICAL);

        assertThat(definition.getRequiredField("customer"))
                .extracting("fieldtype", "storage", "options")
                .containsExactly(BFieldType.LINK, FieldStorage.PHYSICAL, "Customer");

        assertThat(definition.getRequiredField("score"))
                .extracting("fieldtype", "storage", "defaultValue")
                .containsExactly(BFieldType.FLOAT, FieldStorage.PHYSICAL, 0);

        assertThat(definition.getRequiredField("checklist"))
                .extracting("fieldtype", "storage")
                .containsExactly(BFieldType.TEXT, FieldStorage.JSONB);

        assertThat(definition.getRequiredField("terminal"))
                .extracting("fieldtype", "storage")
                .containsExactly(BFieldType.TEXT, FieldStorage.JSONB);

        assertThat(definition.getRequiredField("items"))
                .extracting("fieldtype", "storage", "options", "inListView")
                .containsExactly(BFieldType.TABLE, FieldStorage.JSONB, "Inspection Item", true);

        assertThat(definition.getRequiredField("computed_status"))
                .extracting("fieldtype", "storage")
                .containsExactly(BFieldType.DATA, FieldStorage.JSONB);
    }

    @Test
    void shouldDefaultTableNameFromDocumentTypeWhenOmitted() {
        BaobabExtractedSchemaContract contract = new BaobabExtractedSchemaContract(
                "Warehouse Entry",
                "Warehouse Entry",
                "stock",
                null,
                true,
                null,
                false,
                false,
                false,
                null,
                false,
                List.of());

        BResourceDefinition definition = new BaobabExtractedSchemaMapper().map(contract);

        assertThat(definition.tableName()).isEqualTo("tabWarehouseEntry");
    }
}
