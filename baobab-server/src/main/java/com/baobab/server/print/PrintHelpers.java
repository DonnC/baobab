package com.baobab.server.print;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.utils.BaobabAmountWords;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.server.api.BaobabDocumentResponseFormatter;
import com.baobab.server.template.SandboxedTemplates;
import freemarker.template.SimpleNumber;
import freemarker.template.SimpleScalar;
import freemarker.template.TemplateMethodModelEx;
import freemarker.template.TemplateModelException;
import freemarker.template.TemplateNumberModel;
import freemarker.template.TemplateScalarModel;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Functions a print template may call beside its record's own values:
 * <ul>
 *   <li>{@code record("Task", doc.task_ref)} reads another record by its exact name or id, as the person printing may
 *   read it, and gives its fields formatted as a printout prints them ({@code ${record("Task", raw.task_ref).status}});
 *   at most {@value #MAX_RECORDS} different records a printout;</li>
 *   <li>{@code amountInWords(raw.total, "USD")} writes an amount in words; also {@code amountInWords(raw.total, "rand", "cents")}.</li>
 * </ul>
 */
@Component
class PrintHelpers {
    static final int MAX_RECORDS = 20;

    private final BaobabReadableRecords readable;
    private final BResourceRegistry registry;
    private final PrintModel models;
    private final BaobabDocumentResponseFormatter formatter;

    PrintHelpers(BaobabReadableRecords readable, BResourceRegistry registry, PrintModel models, BaobabDocumentResponseFormatter formatter) {
        this.readable = readable;
        this.registry = registry;
        this.models = models;
        this.formatter = formatter;
    }

    /** The functions for one printout; {@code record} only when the layout calls it, so a printout reads nothing extra. */
    Map<String, Object> forPrintout(String layoutText) {
        Map<String, Object> helpers = new HashMap<>();
        helpers.put("amountInWords", AMOUNT_IN_WORDS);
        if (layoutText != null && layoutText.contains("record(")) helpers.put("record", new Lookups());
        return helpers;
    }

    private static final TemplateMethodModelEx AMOUNT_IN_WORDS = arguments -> {
        if (arguments.size() < 2 || arguments.size() > 3) {
            throw new TemplateModelException("amountInWords takes an amount and a currency, or an amount and its two unit names.");
        }
        BigDecimal amount = number(arguments.get(0));
        if (amount == null) return new SimpleScalar("");
        return new SimpleScalar(arguments.size() == 2
                ? BaobabAmountWords.amount(amount, text(arguments.get(1)))
                : BaobabAmountWords.amount(amount, text(arguments.get(1)), text(arguments.get(2))));
    };

    /** One printout's lookups: each record is read once, and a printout reads at most MAX_RECORDS. */
    private final class Lookups implements TemplateMethodModelEx {
        private final Map<String, Object> read = new HashMap<>();

        @Override
        public Object exec(@SuppressWarnings("rawtypes") List arguments) throws TemplateModelException {
            if (arguments.size() != 2) throw new TemplateModelException("record takes a document type and a record's name.");
            String type = text(arguments.get(0));
            String key = text(arguments.get(1));
            if (key.isBlank()) return Map.of();
            String cacheKey = type + "\u0000" + key;
            if (read.containsKey(cacheKey)) return read.get(cacheKey);
            if (read.size() >= MAX_RECORDS) {
                throw new TemplateModelException("A printout reads at most " + MAX_RECORDS + " other records with record().");
            }
            if (registry.find(type).isEmpty() || registry.isTableRows(type)) {
                throw new TemplateModelException("record() can't read \"" + type + "\": there is no such document type.");
            }
            Object fields;
            try {
                fields = SandboxedTemplates.model(fields(type, key));
            } catch (BaobabPermissionDeniedException unreadable) {
                fields = Map.of(); // as a hidden field prints empty, a record the person may not read prints nothing
            }
            read.put(cacheKey, fields);
            return fields;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> fields(String type, String key) {
        BaobabReadableRecords.Readable records = readable.of(type);
        List<FilterCriterion> byName = List.of(new FilterCriterion(BaobabConstants.FIELD_NAME, SqlFilterOperator.EQ, key));
        List<UUID> ids = records.idsWhere(byName, 1);
        if (ids.isEmpty()) {
            ids = BaobabUuidUtils.parseUuid(key)
                    .map(id -> records.idsWhere(List.of(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.EQ, id)), 1))
                    .orElse(List.of());
        }
        if (ids.isEmpty()) return Map.of();
        Map<String, Object> record = records.load(ids).get(ids.get(0));
        if (record == null) return Map.of();
        // Formatted as the printout formats its own record: dates, numbers, Links by title; secrets and tables left out.
        Object doc = models.build(type, formatter.format(type, new LinkedHashMap<>(record))).get("doc");
        return doc instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static BigDecimal number(Object value) throws TemplateModelException {
        if (value instanceof TemplateNumberModel number) return new BigDecimal(number.getAsNumber().toString());
        String text = text(value).replace(",", "").strip();
        if (text.isEmpty()) return null;
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException notANumber) {
            throw new TemplateModelException("amountInWords needs a number, such as raw.total, not \"" + text + "\".");
        }
    }

    private static String text(Object value) throws TemplateModelException {
        if (value == null) return "";
        if (value instanceof TemplateScalarModel scalar) return scalar.getAsString();
        if (value instanceof SimpleNumber number) return number.getAsNumber().toString();
        return String.valueOf(value);
    }
}
