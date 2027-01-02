package com.baobab.server.print;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabPrintException;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.settings.BaobabSettings;
import com.baobab.core.utils.BaobabDurations;
import com.baobab.core.utils.BaobabFieldValues;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.server.api.RecordTitle;
import com.baobab.server.authoring.BaobabDocumentAuthoringRecord;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import com.baobab.server.files.BaobabFileService;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.io.InputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * What a print layout sees of one record: its form's sections and columns with labels and formatted values, its
 * tables, and plain {@code doc} and {@code raw} maps by field name. Built from the record as the caller may read it
 * (field rules already applied), so a field they may not see is simply absent. Buttons, passwords and form help text
 * never print; a field shown only on a condition prints only when it has a value.
 */
@Component
class PrintModel {

    /** Rows one table prints; past this the printout says how many more were left out (the totals still count them). */
    static final int MAX_ROWS = 10_000;
    /** Past this many rows a table still prints, and the Print dialog warns that the printout is long. */
    static final int LONG_TABLE = 1_000;
    /** Columns that fit across a page; a wider table prints its list columns, or its first ones. */
    static final int MAX_COLUMNS = 12;
    /** Columns a table carries for designs and templates to choose from; the form's printout shows {@link #MAX_COLUMNS}. */
    static final int MAX_AVAILABLE_COLUMNS = 24;
    /** An image larger than this prints as its file name. */
    static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;
    /** Images one printout may embed, in bytes. */
    static final int MAX_IMAGES_BYTES = 12 * 1024 * 1024;

    private static final Set<String> SKIPPED = Set.of("button", "password", "html");
    private static final Set<String> TABLES = Set.of("table", "childtable", "jsontable");
    private static final Safelist RICH_TEXT = Safelist.relaxed().removeProtocols("img", "src", "http", "https")
            .addProtocols("img", "src", "data").removeTags("a").addTags("span", "s", "u", "hr")
            .addAttributes("img", "data-barcode", "data-value", "data-size", "data-height", "data-color", "data-label");

    private final BaobabDocumentAuthoringService authoring;
    private final BResourceRegistry registry;
    private final BaobabReadableRecords readable;
    private final BaobabFileService files;

    PrintModel(BaobabDocumentAuthoringService authoring, BResourceRegistry registry, BaobabReadableRecords readable,
            BaobabFileService files) {
        this.authoring = authoring;
        this.registry = registry;
        this.readable = readable;
        this.files = files;
    }

    /** The model for {@code record}, as returned to the caller by the document API. */
    Map<String, Object> build(String documentType, Map<String, Object> record) {
        BResourceDefinition definition = registry.getRequired(documentType);
        JsonNode schema = authoring.findWithCustomizations(documentType).map(BaobabDocumentAuthoringRecord::vantSchema).orElse(null);
        Images images = new Images();
        Map<String, Map<String, String>> titles = linkTitles(schema, List.of(record));
        Map<String, Object> doc = new LinkedHashMap<>();
        Map<String, Object> tables = new LinkedHashMap<>();
        List<Object> sections = new ArrayList<>();
        // Every field the person may see, for designs and templates; the form printout below keeps its print rules.
        Map<String, Object> all = new LinkedHashMap<>();
        // A form in steps prints every step in order, each step's title above its sections.
        List<Map.Entry<String, JsonNode>> parts = new ArrayList<>();
        for (JsonNode step : iterable(schema == null ? null : schema.path("steps")))
            for (JsonNode section : iterable(step.path("sections"))) parts.add(Map.entry(text(step, "title"), section));
        if (parts.isEmpty())
            for (JsonNode section : iterable(schema == null ? null : schema.path("sections"))) parts.add(Map.entry("", section));
        String lastStep = null;
        for (Map.Entry<String, JsonNode> part : parts) {
            JsonNode section = part.getValue();
            boolean leftOut = section.path("hidden").asBoolean(false) || section.path("print_hide").asBoolean(false);
            // A section shown on a condition prints only the fields that have a value, like a conditional field.
            boolean conditionalSection = !text(section, "depends_on").isBlank();
            List<Object> columns = new ArrayList<>();
            for (JsonNode column : iterable(section.path("columns"))) {
                List<Object> fields = new ArrayList<>();
                for (JsonNode field : iterable(column.path("fields"))) {
                    Map<String, Object> printed = field(field, record, titles, images, tables);
                    if (printed == null) continue;
                    all.put((String) printed.get("fieldname"), printed);
                    doc.put((String) printed.get("fieldname"), printed.getOrDefault("value", printed.getOrDefault("html", printed.getOrDefault("code", ""))));
                    boolean conditional = conditionalSection || !text(field, "depends_on").isBlank();
                    if (leftOut || field.path("print_hide").asBoolean(false)
                            || (conditional && empty(record.get(printed.get("fieldname"))))) continue;
                    fields.add(printed);
                }
                if (!fields.isEmpty()) columns.add(fields);
            }
            if (columns.isEmpty()) continue;
            Map<String, Object> printed = new LinkedHashMap<>();
            String step = part.getKey();
            printed.put("step", step.isBlank() || step.equals(lastStep) ? "" : step);
            lastStep = step;
            printed.put("label", text(section, "label"));
            printed.put("columns", columns);
            sections.add(printed);
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        // Secret fields never print, not even from a custom template.
        Set<String> secrets = new HashSet<>();
        definition.fields().forEach(field -> { if (field.fieldtype() == BFieldType.SECRET) secrets.add(field.fieldname()); });
        record.forEach((key, value) -> {
            if (!secrets.contains(key) && !(value instanceof Collection<?>) && !(value instanceof Map<?, ?>)) raw.put(key, value);
        });
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("type", documentType);
        document.put("label", definition.resourceLabel());
        document.put("name", String.valueOf(record.getOrDefault("name", "")));
        document.put("title", RecordTitle.of(definition, record));
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("document", document);
        model.put("sections", sections);
        model.put("fields", all);
        model.put("doc", doc);
        model.put("raw", raw);
        model.put("tables", tables);
        // Long tables print anyway; the Print dialog shows these notes, which never appear on the page itself.
        model.put("notes", tables.values().stream().map(table -> ((Map<?, ?>) table).get("note")).filter(Objects::nonNull)
                .map(String::valueOf).toList());
        return model;
    }

    private Map<String, Object> field(JsonNode field, Map<String, Object> record, Map<String, Map<String, String>> titles,
            Images images, Map<String, Object> tables) {
        String name = text(field, "fieldname");
        String type = text(field, "fieldtype").toLowerCase(Locale.ROOT);
        if (name.isBlank() || SKIPPED.contains(type) || field.path("hidden").asBoolean(false) || !record.containsKey(name)) {
            return null;
        }
        Object value = record.get(name);
        Map<String, Object> printed = new LinkedHashMap<>();
        printed.put("fieldname", name);
        printed.put("label", text(field, "label").isBlank() ? name : text(field, "label"));
        printed.put("type", type);
        if (TABLES.contains(type)) {
            Map<String, Object> table = table(field, value, images);
            printed.put("table", table);
            tables.put(name, table);
            return printed;
        }
        switch (type) {
            case "text editor" -> printed.put("html", clean(value));
            case "code" -> printed.put("code", value == null ? "" : String.valueOf(value));
            case "attach", "signature" -> {
                Optional<String> image = images.of(value);
                image.ifPresent(uri -> printed.put("image", uri));
                printed.put("value", image.isPresent() ? "" : fileName(value));
            }
            case "color" -> {
                String color = value == null ? "" : String.valueOf(value);
                if (color.matches("#[0-9A-Fa-f]{3,8}")) printed.put("color", color);
                printed.put("value", color);
            }
            default -> printed.put("value", printed(field, type, value, titles.getOrDefault(name, Map.of()), record));
        }
        return printed;
    }

    private Map<String, Object> table(JsonNode field, Object value, Images images) {
        List<?> rows = value instanceof List<?> list ? list : List.of();
        List<JsonNode> candidates = new ArrayList<>();
        String child = text(field, "options");
        JsonNode childSchema = child.isBlank() ? null
                : authoring.findWithCustomizations(child).map(BaobabDocumentAuthoringRecord::vantSchema).orElse(null);
        // A Table field carries its columns; a child table's come from its own form.
        if (field.path("table_fields").isArray() && !field.path("table_fields").isEmpty()) {
            field.path("table_fields").forEach(candidates::add);
        } else {
            for (JsonNode section : iterable(childSchema == null ? null : childSchema.path("sections")))
                for (JsonNode column : iterable(section.path("columns")))
                    candidates.addAll(iterableList(column.path("fields")));
        }
        List<JsonNode> columns = new ArrayList<>();
        for (JsonNode cell : candidates) {
            String cellType = text(cell, "fieldtype").toLowerCase(Locale.ROOT);
            if (!SKIPPED.contains(cellType) && !TABLES.contains(cellType) && !cell.path("hidden").asBoolean(false)
                    && !cell.path("print_hide").asBoolean(false)) columns.add(cell);
        }
        // Columns marked for the list print when the table has more than fit across a page.
        List<JsonNode> listed = columns.stream().filter(cell -> cell.path("in_list_view").asBoolean(false)).toList();
        List<JsonNode> available = new ArrayList<>(columns.subList(0, Math.min(columns.size(), MAX_AVAILABLE_COLUMNS)));
        if (columns.size() > MAX_COLUMNS && !listed.isEmpty()) columns = new ArrayList<>(listed);
        List<Map<String, Object>> rowMaps = new ArrayList<>();
        for (Object row : rows) if (row instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, cell) -> copy.put(String.valueOf(key), cell));
            rowMaps.add(copy);
        }
        if (columns.isEmpty() && !rowMaps.isEmpty()) {
            // A table without its own form, such as a JSON table: its rows' own keys, in order.
            for (String key : rowMaps.get(0).keySet()) {
                if (key.equals("name") || key.equals("idx") || key.startsWith("_")) continue;
                columns.add(JsonNodeFactory.instance.objectNode().put("fieldname", key).put("label", key));
            }
        }
        if (available.isEmpty()) available = new ArrayList<>(columns.subList(0, Math.min(columns.size(), MAX_AVAILABLE_COLUMNS)));
        if (columns.size() > MAX_COLUMNS) columns = columns.subList(0, MAX_COLUMNS);
        for (JsonNode column : columns) if (!available.contains(column)) available.add(column);
        Map<String, Map<String, String>> titles = linkTitles(childSchema, rowMaps);
        List<Object> headers = new ArrayList<>();
        for (JsonNode column : columns) headers.add(header(column));
        List<Object> availableHeaders = new ArrayList<>();
        for (JsonNode column : available) availableHeaders.add(header(column));
        List<Object> printedRows = new ArrayList<>();
        for (Map<String, Object> row : rowMaps.subList(0, Math.min(rowMaps.size(), MAX_ROWS))) {
            Map<String, Object> printed = new LinkedHashMap<>();
            for (JsonNode column : available) {
                String name = text(column, "fieldname");
                String type = text(column, "fieldtype").toLowerCase(Locale.ROOT);
                Object cell = row.get(name);
                printed.put(name, type.equals("attach") || type.equals("signature") ? fileName(cell)
                        : type.equals("text editor") ? Jsoup.parse(cell == null ? "" : String.valueOf(cell)).text()
                        : printed(column, type, cell, titles.getOrDefault(name, Map.of()), row));
            }
            printedRows.add(printed);
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("columns", headers);
        table.put("available", availableHeaders);
        table.put("rows", printedRows);
        table.put("totals", totals(available, rowMaps));
        table.put("count", rowMaps.size());
        table.put("more", Math.max(0, rowMaps.size() - MAX_ROWS));
        if (rowMaps.size() > LONG_TABLE) table.put("note", "Too many records in " + (text(field, "label").isBlank() ? "a table" : text(field, "label")) + ".");
        return table;
    }

    private static Map<String, Object> header(JsonNode column) {
        return Map.of("fieldname", text(column, "fieldname"),
                "label", text(column, "label").isBlank() ? text(column, "fieldname") : text(column, "label"));
    }

    /** Number columns that total by default: amounts, totals, costs, tax, hours and quantities. */
    private static final Pattern TOTALLED = Pattern.compile(
            "(?i)\\b(amount|total|subtotal|cost|tax|vat|hours|quantity|qty)\\b");
    /** Never totalled by default, whatever else the label says: a sum of rates, prices or per-unit costs means nothing. */
    private static final Pattern PER_UNIT = Pattern.compile(
            "(?i)\\b(unit|rate|price|per|each|percent|percentage|discount %|%)|%");

    /** Sums of the number columns marked to total ({@code print_total}), or that total by default; empty when none. */
    private static Map<String, String> totals(List<JsonNode> columns, List<Map<String, Object>> rows) {
        Map<String, String> totals = new LinkedHashMap<>();
        if (rows.size() < 2) return totals;
        for (JsonNode column : columns) {
            String type = text(column, "fieldtype").toLowerCase(Locale.ROOT);
            boolean wanted = column.has("print_total") ? column.path("print_total").asBoolean(false)
                    : TOTALLED.matcher(text(column, "label")).find() && !PER_UNIT.matcher(text(column, "label")).find();
            if (!wanted || !Set.of("int", "float", "currency", "duration").contains(type)) continue;
            BigDecimal sum = BigDecimal.ZERO;
            for (Map<String, Object> row : rows) {
                Object cell = row.get(text(column, "fieldname"));
                if (cell == null || String.valueOf(cell).isBlank()) continue;
                try {
                    sum = sum.add(new BigDecimal(String.valueOf(cell).trim()));
                } catch (NumberFormatException notANumber) {
                    // A cell that isn't a number adds nothing.
                }
            }
            // A currency read from each row has no single code for the total, so the total shows the number alone.
            String code = currencyCode(column, Map.of());
            String total = sum.toPlainString();
            totals.put(text(column, "fieldname"), withUnit(type, code, decimals(column, type, total).orElseGet(() -> format(type, total, Map.of()))));
        }
        return totals;
    }

    /** Titles of linked records, one batched read per linked type; links the caller may not read get no title. */
    private Map<String, Map<String, String>> linkTitles(JsonNode schema, List<Map<String, Object>> rows) {
        Map<String, String> linkTargets = new LinkedHashMap<>();
        for (JsonNode section : iterable(schema == null ? null : schema.path("sections")))
            for (JsonNode column : iterable(section.path("columns")))
                for (JsonNode field : iterable(column.path("fields")))
                    if (text(field, "fieldtype").equalsIgnoreCase("link") && !text(field, "options").isBlank())
                        linkTargets.put(text(field, "fieldname"), text(field, "options"));
        Map<String, Set<UUID>> idsByType = new HashMap<>();
        linkTargets.forEach((field, target) -> {
            for (Map<String, Object> row : rows)
                BaobabUuidUtils.parseUuid(String.valueOf(row.get(field))).ifPresent(id -> idsByType.computeIfAbsent(target, key -> new HashSet<>()).add(id));
        });
        Map<String, Map<String, String>> titlesByType = new HashMap<>();
        idsByType.forEach((target, ids) -> {
            Optional<BResourceDefinition> definition = registry.find(target);
            if (definition.isEmpty()) return;
            Map<String, String> titles = new HashMap<>();
            try {
                readable.of(target).load(ids).forEach((id, payload) -> titles.put(id.toString(), RecordTitle.of(definition.get(), payload)));
            } catch (RuntimeException notReadable) {
                // The caller may not read that type: its links print without titles.
            }
            titlesByType.put(target, titles);
        });
        Map<String, Map<String, String>> byField = new HashMap<>();
        linkTargets.forEach((field, target) -> byField.put(field, titlesByType.getOrDefault(target, Map.of())));
        return byField;
    }

    static String format(String type, Object value, Map<String, String> titles) {
        if (value == null) return "";
        return switch (type) {
            case "check" -> BaobabFieldValues.isTruthy(value) ? "Yes" : "No";
            case "link" -> titles.getOrDefault(String.valueOf(value), BaobabUuidUtils.parseUuid(String.valueOf(value)).isPresent() ? "" : String.valueOf(value));
            case "int" -> number(value, false);
            case "float", "currency", "percent" -> number(value, true);
            case "duration" -> BaobabDurations.format(value);
            case "date" -> date(value, false);
            case "datetime" -> date(value, true);
            case "multiselect" -> value instanceof Collection<?> items ? String.join(", ", items.stream().map(String::valueOf).toList()) : String.valueOf(value);
            default -> value instanceof Collection<?> || value instanceof Map<?, ?> ? "" : String.valueOf(value);
        };
    }

    /** A value as printed: formatted by its type, with its currency code or % sign. */
    private static String printed(JsonNode field, String type, Object value, Map<String, String> titles, Map<String, Object> values) {
        String text = decimals(field, type, value).orElseGet(() -> format(type, value, titles));
        return text.isBlank() ? text : withUnit(type, currencyCode(field, values), text);
    }

    private static String withUnit(String type, String code, String text) {
        return switch (type) {
            case "currency" -> code.isBlank() ? text : code + " " + text;
            case "percent" -> text + "%";
            default -> text;
        };
    }

    /** A Currency field's code: fixed in its options (USD), or the value of the field its options names. */
    static String currencyCode(JsonNode field, Map<String, Object> values) {
        String option = text(field, "options").trim();
        if (option.matches("[A-Z]{3}")) return option;
        Object code = option.isBlank() ? null : values.get(option);
        String value = code == null ? "" : String.valueOf(code).trim();
        return value.matches("[A-Za-z]{3}") ? value.toUpperCase(Locale.ROOT) : "";
    }

    /** Float, Currency and Percent print their decimal places ({@code precision}, 2 for Currency and Percent): 4.80, not 4.8. */
    private static Optional<String> decimals(JsonNode field, String type, Object value) {
        boolean money = type.equals("currency") || type.equals("percent");
        if (value == null || !Set.of("float", "currency", "percent").contains(type) || (!money && !field.path("precision").canConvertToInt())) {
            return Optional.empty();
        }
        int places = field.path("precision").canConvertToInt() ? Math.max(0, Math.min(9, field.path("precision").asInt())) : 2;
        try {
            return Optional.of(regional().number(new BigDecimal(String.valueOf(value).trim()), places));
        } catch (NumberFormatException notANumber) {
            return Optional.empty();
        }
    }

    private static String number(Object value, boolean decimals) {
        try {
            BigDecimal number = new BigDecimal(String.valueOf(value).trim());
            DecimalFormat format = new DecimalFormat(decimals ? "#,##0.##########" : "#,##0", regional().symbols());
            if (decimals && number.scale() > 0) format.setMinimumFractionDigits(Math.min(number.stripTrailingZeros().scale(), 10));
            return format.format(number);
        } catch (NumberFormatException notANumber) {
            return String.valueOf(value);
        }
    }

    /** The workspace's formats (System Settings → Regional), or Baobab's own outside a running application. */
    private static BaobabSettings.Regional regional() {
        try {
            return Baobab.settings().regional();
        } catch (RuntimeException notRunning) {
            return BaobabSettings.Regional.defaults();
        }
    }

    private static String date(Object value, boolean withTime) {
        String text = String.valueOf(value);
        var regional = regional();
        try {
            if (!withTime) return regional.date(LocalDate.parse(text.length() >= 10 ? text.substring(0, 10) : text));
            try {
                return regional.dateTime(OffsetDateTime.parse(text).toInstant());
            } catch (RuntimeException local) {
                return regional.dateTime(LocalDateTime.parse(text.replace(' ', 'T')));
            }
        } catch (RuntimeException notADate) {
            return text;
        }
    }

    static String clean(Object value) {
        return value == null ? "" : Jsoup.clean(String.valueOf(value), RICH_TEXT);
    }

    private static String fileName(Object value) {
        if (value instanceof Map<?, ?> media && media.get("name") != null) return String.valueOf(media.get("name"));
        String text = value == null ? "" : String.valueOf(value);
        return text.startsWith("data:") ? "" : text;
    }

    private static boolean empty(Object value) {
        return value == null || (value instanceof String text && text.isBlank()) || (value instanceof Collection<?> items && items.isEmpty())
                || Boolean.FALSE.equals(value);
    }

    private static List<JsonNode> iterableList(JsonNode node) {
        List<JsonNode> list = new ArrayList<>();
        iterable(node).forEach(list::add);
        return list;
    }

    private static Iterable<JsonNode> iterable(JsonNode node) {
        return node == null || !node.isArray() ? List.of() : node;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? "" : value.asString("");
    }

    /** Images embedded as data URIs, within the size limits; anything else prints as its file name. */
    private final class Images {
        private int used;

        Optional<String> of(Object value) {
            if (value instanceof String text && text.startsWith("data:image/") && text.contains(";base64,")) {
                return take(text.length() * 3 / 4) ? Optional.of(text) : Optional.empty();
            }
            Object id = value instanceof Map<?, ?> media ? media.get("fileId") : value;
            Optional<UUID> fileId = id == null ? Optional.empty() : BaobabFileService.fileIdOf(String.valueOf(id));
            if (fileId.isEmpty()) return Optional.empty();
            try {
                String type = files.resolveMediaType(fileId.get()).toString();
                if (!type.startsWith("image/") || type.contains("svg")) return Optional.empty();
                try (InputStream in = files.loadContent(fileId.get()).getInputStream()) {
                    byte[] bytes = in.readNBytes(MAX_IMAGE_BYTES + 1);
                    if (bytes.length > MAX_IMAGE_BYTES || !take(bytes.length)) return Optional.empty();
                    return Optional.of("data:" + type + ";base64," + Base64.getEncoder().encodeToString(bytes));
                }
            } catch (Exception unreadable) {
                return Optional.empty();
            }
        }

        private boolean take(int bytes) {
            if (used + bytes > MAX_IMAGES_BYTES) return false;
            used += bytes;
            return true;
        }
    }
}
