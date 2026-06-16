package com.baobab.core.schema;

import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.FieldStorage;

import java.util.ArrayList;
import java.util.List;

/**
 * Interprets Vant Flow document definitions into Baobab's backend wrapper schema.
 *
 * <p>This interpreter is the seam between UI-first authoring and backend-native
 * generation. Vant remains the source for form structure and rendering, while
 * Baobab derives typed backend metadata, Java field types, and later migration
 * inputs from the same authored definition.</p>
 */
public class BaobabVantSchemaInterpreter {

    public BaobabDocumentSchema interpret(VantDocumentDefinition vantDocument) {
        List<BaobabDocumentField> fields = new ArrayList<>();
        for (VantSection section : vantDocument.sections()) {
            for (VantColumn column : section.columns()) {
                for (VantField field : column.fields()) {
                    if (isUiOnlyField(field.fieldtype())) {
                        continue;
                    }
                    fields.add(toBaobabField(field));
                }
            }
        }

        return new BaobabDocumentSchema(
                vantDocument.name(),
                vantDocument.module(),
                "tab" + vantDocument.name(),
                List.copyOf(fields)
        );
    }

    private BaobabDocumentField toBaobabField(VantField field) {
        return new BaobabDocumentField(
                field.id(),
                field.fieldname(),
                field.label(),
                field.fieldtype(),
                mapFieldType(field.fieldtype()),
                mapJavaType(field.fieldtype()),
                mapStorage(field.fieldtype()),
                field.mandatory(),
                field.defaultValue(),
                field.options(),
                field.description()
        );
    }

    private BFieldType mapFieldType(String vantFieldType) {
        return switch (vantFieldType) {
            case "Data", "Password", "Attach", "Signature" -> BFieldType.DATA;
            case "Text", "Text Editor", "Table" -> BFieldType.TEXT;
            case "Select" -> BFieldType.SELECT;
            case "Int" -> BFieldType.INT;
            case "Float" -> BFieldType.FLOAT;
            case "Date" -> BFieldType.DATE;
            case "Datetime", "Time" -> BFieldType.DATETIME;
            case "Link" -> BFieldType.LINK;
            case "Check" -> BFieldType.BOOLEAN;
            default -> throw new IllegalArgumentException("Unsupported Vant fieldtype for Baobab backend mapping: " + vantFieldType);
        };
    }

    private String mapJavaType(String vantFieldType) {
        return switch (vantFieldType) {
            case "Data", "Text", "Text Editor", "Select", "Password", "Attach", "Signature", "Time" -> "String";
            case "Link" -> "UUID";
            case "Int" -> "Integer";
            case "Float" -> "BigDecimal";
            case "Date" -> "LocalDate";
            case "Datetime" -> "Instant";
            case "Check" -> "Boolean";
            case "Table" -> "List<Map<String, Object>>";
            default -> throw new IllegalArgumentException("Unsupported Vant fieldtype for Java mapping: " + vantFieldType);
        };
    }

    private FieldStorage mapStorage(String vantFieldType) {
        return switch (vantFieldType) {
            case "Data", "Select", "Link", "Check", "Int", "Date", "Datetime", "Float" -> FieldStorage.PHYSICAL;
            case "Attach", "Signature" -> FieldStorage.JSONB;
            default -> FieldStorage.JSONB;
        };
    }

    private boolean isUiOnlyField(String vantFieldType) {
        return "Button".equals(vantFieldType);
    }
}
