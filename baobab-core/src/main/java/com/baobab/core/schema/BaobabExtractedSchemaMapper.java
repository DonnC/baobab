package com.baobab.core.schema;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.utils.BaobabConstants;
import java.util.Locale;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.baobab.core.utils.BaobabTextUtils.hasText;
import static com.baobab.core.utils.BaobabTextUtils.normalizedKey;

@Component
public class BaobabExtractedSchemaMapper {

    public BResourceDefinition map(BaobabExtractedSchemaContract contract) {
        List<BFieldDefinition> fields = contract.fields() == null
                ? List.of()
                : contract.fields().stream().map(this::mapField).toList();

        return new BResourceDefinition(
                contract.documentType(),
                defaultLabel(contract),
                contract.module(),
                defaultTableName(contract),
                contract.tenantScoped(),
                contract.autoname(),
                contract.trackChanges(),
                contract.userCannotCreate(),
                contract.virtualDocument(),
                contract.persistenceAdapter(),
                contract.single(),
                contract.trackViews(),
                fields,
                contract.isChildTable() ? null : contract.tree(),
                contract.isChildTable() ? null : contract.indexes(),
                !contract.isChildTable() && contract.submittable());
    }

    private BFieldDefinition mapField(BaobabExtractedFieldContract field) {
        BFieldType mappedType = mapFieldType(field);
        // A sibling-selected target is a presentation hint, not a fixed UUID relationship.
        // Preserve string names/draft references and do not generate foreign keys for these fields.
        if (mappedType == BFieldType.LINK && field.options() != null
                && field.options().startsWith(BaobabConstants.Metadata.DYNAMIC_LINK_PREFIX)) {
            mappedType = BFieldType.DATA;
        }
        return new BFieldDefinition(
                field.fieldId(),
                field.fieldname(),
                field.label(),
                mappedType,
                mapStorage(mappedType, field),
                field.required(),
                defaultValue(mappedType, field.defaultValue()),
                field.indexed(),
                field.inListView(),
                field.options(),
                field.unique(),
                field.fetchFrom(),
                field.noCopy(),
                mappedType.keepsDecimals() ? field.precision() : null,
                mappedType == BFieldType.LINK ? field.linkFilters() : null);
    }

    /** Check fields keep their default as "0" or "1"; the runtime field is a boolean. */
    private Object defaultValue(BFieldType fieldType, Object value) {
        if (fieldType != BFieldType.BOOLEAN || value == null || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0;
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        return text.equals("1") || text.equals("true") || text.equals("yes");
    }

    /** Whether a form builder field type means a table, in any of the spellings the mapper accepts. */
    public static boolean isTableType(String fieldtype) {
        return switch (normalizedKey(fieldtype)) {
            case "table", "json table", "jsontable", "childtable" -> true;
            default -> false;
        };
    }

    private BFieldType mapFieldType(BaobabExtractedFieldContract field) {
        return switch (normalizedKey(field.fieldtype())) {
            case "data", "attach", "signature", "url", "color" -> BFieldType.DATA;
            case "password", "secret" -> BFieldType.SECRET;
            // A table that names a row type is a real table, however the form builder labels it, so its rows get
            // Secret sealing, hidden fields and row access like any shipped table. Inline rows with no row type stay text.
            case "table", "json table", "jsontable" -> field.options() != null && !field.options().isBlank()
                    ? BFieldType.TABLE : BFieldType.TEXT;
            case "text", "html", "text editor", "texteditor", "code" -> BFieldType.TEXT;
            case "select" -> BFieldType.SELECT;
            case "multiselect", "multi select" -> BFieldType.MULTISELECT;
            case "int" -> BFieldType.INT;
            case "float" -> BFieldType.FLOAT;
            case "currency" -> BFieldType.CURRENCY;
            case "percent" -> BFieldType.PERCENT;
            case "duration" -> BFieldType.DURATION;
            case "date" -> BFieldType.DATE;
            case "datetime", "time" -> BFieldType.DATETIME;
            case "link" -> BFieldType.LINK;
            case "check" -> BFieldType.BOOLEAN;
            case "childtable" -> BFieldType.TABLE;
            default -> throw new BaobabValidationException(
                    "The field " + field.fieldname() + " has an unknown field type: " + field.fieldtype() + ".");
        };
    }

    private FieldStorage mapStorage(BFieldType fieldType, BaobabExtractedFieldContract field) {
        if (field.virtual()) {
            return FieldStorage.JSONB;
        }
        if (isAlwaysVirtualField(field.fieldtype())) {
            return FieldStorage.JSONB;
        }
        if (fieldType == BFieldType.TABLE) {
            return FieldStorage.JSONB;
        }
        if (fieldType == BFieldType.TEXT || fieldType == BFieldType.MULTISELECT) {
            return FieldStorage.JSONB;
        }
        return FieldStorage.PHYSICAL;
    }

    private String defaultLabel(BaobabExtractedSchemaContract contract) {
        return hasText(contract.resourceLabel()) ? contract.resourceLabel() : contract.documentType();
    }

    private String defaultTableName(BaobabExtractedSchemaContract contract) {
        return BResourceDefinition.tableFor(contract.documentType());
    }

    private boolean isAlwaysVirtualField(String fieldtype) {
        String normalized = normalizedKey(fieldtype);
        return "attach".equals(normalized)
                || "signature".equals(normalized)
                || "html".equals(normalized);
    }
}
