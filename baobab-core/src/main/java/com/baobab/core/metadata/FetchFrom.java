package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabConstants;

import java.util.Optional;

/** Where a field copies its value from: {@code customer.email} is {@code email} of the record the Link {@code customer} points to. */
public record FetchFrom(String link, String field) {

    public static Optional<FetchFrom> of(BFieldDefinition definition) {
        String text = definition.fetchFrom();
        int dot = text == null ? -1 : text.indexOf('.');
        return dot < 1 || dot == text.length() - 1 ? Optional.empty()
                : Optional.of(new FetchFrom(text.substring(0, dot).strip(), text.substring(dot + 1).strip()));
    }

    /** Refuses a design that names a missing link or field, or one that would copy a secret or a table. */
    public static void requireValid(BResourceDefinition definition, BResourceRegistry registry) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.fetchFrom() == null || field.fetchFrom().isBlank()) continue;
            FetchFrom source = of(field).orElseThrow(() -> invalid(field, "must name a Link field and a field of its record, such as customer.email."));
            BFieldDefinition link = field(definition, source.link())
                    .filter(candidate -> candidate.fieldtype() == BFieldType.LINK)
                    .orElseThrow(() -> invalid(field, "needs a Link field named " + source.link() + "."));
            if (!copies(field)) throw invalid(field, "is not possible for this type of field.");
            if (BaobabConstants.FIELD_NAME.equals(source.field())) continue;
            BResourceDefinition target = registry.find(link.options()).orElse(null);
            if (target == null) continue; // Its app may load later.
            if (field(target, source.field()).filter(FetchFrom::copies).isEmpty()) {
                throw invalid(field, "cannot use " + source.field() + " of " + target.resourceLabel() + ".");
            }
        }
    }

    public static boolean copies(BFieldDefinition field) {
        return field.fieldtype() != BFieldType.SECRET && field.fieldtype() != BFieldType.TABLE;
    }

    private static Optional<BFieldDefinition> field(BResourceDefinition definition, String name) {
        return definition.fields().stream().filter(candidate -> candidate.fieldname().equals(name)).findFirst();
    }

    private static BaobabValidationException invalid(BFieldDefinition field, String reason) {
        return new BaobabValidationException("Fill From of " + field.label() + " " + reason);
    }
}
