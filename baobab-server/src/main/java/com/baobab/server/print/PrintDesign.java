package com.baobab.server.print;

import com.baobab.core.barcode.BaobabBarcode;
import com.baobab.core.exception.BaobabPrintException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.authoring.BaobabDocumentAuthoringRecord;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import java.math.RoundingMode;
import java.util.HashSet;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.baobab.core.utils.BaobabConstants;

/**
 * A Print Layout's design: blocks in a header, body and footer, placed side by side by width. Blocks name fields; they
 * print with the same values, formatting and rules as the form printout, so a field the person may not see, a password
 * or a hidden field never prints. A design is checked on save, and again when printed, against the document's fields.
 *
 * <pre>{@code
 * {"body": [
 *   {"type": "heading", "text": "Invoice"},
 *   {"type": "field", "field": "customer", "width": "half"},
 *   {"type": "field", "field": "due_date", "width": "half", "align": "right"},
 *   {"type": "table", "field": "items", "columns": ["item", "qty", "amount"]},
 *   {"type": "text", "text": "Pay {{ customer }} within 30 days.", "print_if": {"field": "status", "op": "!=", "value": "Paid"}}
 * ]}
 * }</pre>
 */
@Component
class PrintDesign {

    static final List<String> ZONES = List.of("header", "body", "footer");
    static final Set<String> TYPES = Set.of("field", "fields", "table", "text", "image", "heading", "divider", "spacer", "page_break",
            "approvals", "signoff", "barcode", "html");
    static final Set<String> OPERATORS = Set.of("=", "!=", ">", ">=", "<", "<=", "is set", "is not set");
    private static final Map<String, Double> WIDTHS = Map.of("full", 1.0, "three_quarters", 0.75, "two_thirds", 2.0 / 3,
            "half", 0.5, "third", 1.0 / 3, "quarter", 0.25);
    static final int MAX_BLOCKS = 300;
    private static final int MAX_FIELDS = 40;
    private static final int MAX_COLUMNS = 20;
    private static final int MAX_TEXT = 20_000;
    /** An HTML block holds a whole template body, such as one moved over from the layout's Body. */
    static final int MAX_HTML = 100_000;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-z_][a-z0-9_]*(?:\\.[a-z_][a-z0-9_]*){0,3})\\s*}}");

    private final BResourceRegistry registry;
    private final BaobabDocumentAuthoringService authoring;

    PrintDesign(BResourceRegistry registry, BaobabDocumentAuthoringService authoring) {
        this.registry = registry;
        this.authoring = authoring;
    }

    /** The HTML blocks' templates in {@code design}, by where they are, for checking them as templates are checked. */
    static Map<String, String> templates(String design) {
        Map<String, String> found = new LinkedHashMap<>();
        if (design == null || design.isBlank()) return found;
        Map<String, Object> parsed = parse(design);
        for (String zone : ZONES) {
            List<Map<String, Object>> blocks = blocks(parsed, zone);
            for (int i = 0; i < blocks.size(); i++) {
                if ("html".equals(text(blocks.get(i), "type")) && !text(blocks.get(i), "html").isBlank()) {
                    found.put(capital(zone) + " block " + (i + 1), text(blocks.get(i), "html"));
                }
            }
        }
        return found;
    }

    /** True when {@code design} has at least one block in any zone. */
    static boolean present(String design) {
        if (design == null || design.isBlank()) return false;
        Map<String, Object> parsed = parse(design);
        return ZONES.stream().anyMatch(zone -> !blocks(parsed, zone).isEmpty());
    }

    /** Throws {@link BaobabPrintException} with a message naming the zone and block when the design is wrong. */
    void check(String documentType, String design) {
        if (design == null || design.isBlank()) return;
        Map<String, Object> parsed = parse(design);
        BResourceDefinition definition = registry.getRequired(documentType);
        Map<String, BFieldDefinition> known = new LinkedHashMap<>();
        definition.fields().forEach(field -> known.put(field.fieldname(), field));
        int count = 0;
        for (String zone : ZONES) {
            List<Map<String, Object>> blocks = blocks(parsed, zone);
            for (int i = 0; i < blocks.size(); i++) {
                if (++count > MAX_BLOCKS) throw invalid("A design has at most " + MAX_BLOCKS + " blocks.");
                checkBlock(blocks.get(i), known, definition.resourceLabel(), capital(zone) + " block " + (i + 1));
            }
        }
    }

    private void checkBlock(Map<String, Object> block, Map<String, BFieldDefinition> known, String label, String where) {
        String type = text(block, "type");
        if (!TYPES.contains(type)) throw invalid(where + ": " + (type.isEmpty() ? "choose what the block prints." : type + " is not a block type."));
        if (!text(block, "width").isEmpty() && !WIDTHS.containsKey(text(block, "width"))) {
            throw invalid(where + ": width is full, three_quarters, two_thirds, half, third or quarter.");
        }
        if (text(block, "text").length() > MAX_TEXT) throw invalid(where + ": text is longer than " + MAX_TEXT + " characters.");
        placeholders(text(block, "text"), known, label, where);
        switch (type) {
            case "field" -> field(block, "field", known, label, where, false);
            case "table" -> {
                field(block, "field", known, label, where, true);
                if (list(block, "columns").size() > MAX_COLUMNS) throw invalid(where + ": a table prints at most " + MAX_COLUMNS + " columns.");
            }
            case "fields" -> {
                List<Object> fields = list(block, "fields");
                if (fields.isEmpty()) throw invalid(where + ": choose the fields it prints.");
                if (fields.size() > MAX_FIELDS) throw invalid(where + ": a group prints at most " + MAX_FIELDS + " fields.");
                for (Object name : fields) field(Map.of("field", String.valueOf(name)), "field", known, label, where, false);
            }
            case "image" -> {
                if (!text(block, "field").isEmpty()) field(block, "field", known, label, where, false);
            }
            case "signoff" -> {
                if (text(block, "lines").lines().count() > 6) throw invalid(where + ": sign-off has at most 6 lines.");
            }
            case "html" -> {
                if (text(block, "html").isBlank()) throw invalid(where + ": write the HTML it prints.");
                if (text(block, "html").length() > MAX_HTML) throw invalid(where + ": HTML is longer than " + MAX_HTML + " characters.");
            }
            case "barcode" -> {
                try {
                    BaobabBarcode.Format.parse(text(block, "format").isEmpty() ? "qr" : text(block, "format"));
                } catch (BaobabValidationException unknown) {
                    throw invalid(where + ": " + unknown.getMessage());
                }
                if (!text(block, "field").isEmpty()) field(block, "field", known, label, where, false);
                else if (text(block, "text").isBlank()) throw invalid(where + ": choose the field or write the text the code holds.");
            }
            default -> { }
        }
        Object condition = block.get("print_if");
        if (condition instanceof Map<?, ?> rule) {
            @SuppressWarnings("unchecked") Map<String, Object> printIf = (Map<String, Object>) rule;
            field(printIf, "field", known, label, where + " (Print only if)", false);
            if (!OPERATORS.contains(text(printIf, "op"))) throw invalid(where + ": Print only if needs one of " + String.join(", ", OPERATORS) + ".");
        }
    }

    /**
     * Each {@code {{ ... }}} in a block's text must name something that prints: a field, {@code document.} or
     * {@code printed.} values, or a field of a linked record through a Link field. A mistyped name is refused here
     * rather than printing nothing.
     */
    private static void placeholders(String text, Map<String, BFieldDefinition> known, String label, String where) {
        if (text.isEmpty()) return;
        Matcher matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) {
            String key = matcher.group(1);
            String first = key.contains(".") ? key.substring(0, key.indexOf('.')) : key;
            if (key.startsWith("document.") || key.startsWith("printed.")) {
                if (!Set.of("document.type", "document.label", "document.name", "document.title", "printed.at", "printed.by").contains(key)) {
                    throw invalid(where + ": {{ " + key + " }} prints nothing. Use document.title, document.name, document.label, printed.at or printed.by,"
                            + " or a field of the record such as {{ " + key.substring(key.indexOf('.') + 1) + " }}.");
                }
                continue;
            }
            if (key.startsWith("linked.")) continue;
            BFieldDefinition field = known.get(first);
            if (field == null && !BaobabConstants.FIELD_NAME.equals(first)) {
                throw invalid(where + ": {{ " + key + " }} names no field of " + label
                        + ". Use a field name, document.title, printed.at, or a linked record's field such as project.client.");
            }
            if (field != null && field.fieldtype() == BFieldType.SECRET) throw invalid(where + ": " + first + " is a password and never prints.");
            if (key.contains(".") && field != null && field.fieldtype() != BFieldType.LINK) {
                throw invalid(where + ": {{ " + key + " }}: " + first + " is not a Link field, so it has no fields of its own.");
            }
        }
    }

    private static void field(Map<String, Object> block, String key, Map<String, BFieldDefinition> known, String label,
            String where, boolean table) {
        String name = text(block, key);
        if (name.isEmpty()) throw invalid(where + ": choose a field.");
        BFieldDefinition field = known.get(name);
        if (field == null) throw invalid(where + ": " + name + " is not a field of " + label + ".");
        if (field.fieldtype() == BFieldType.SECRET) throw invalid(where + ": " + name + " is a password and never prints.");
        if (table != (field.fieldtype() == BFieldType.TABLE)) {
            throw invalid(where + ": " + name + (table ? " is not a table." : " is a table; use a Table block."));
        }
    }

    /**
     * The zone's blocks as rows for {@code design.ftlh}, with conditions applied: blocks whose field the person may not
     * see, or whose condition is false, are left out.
     */
    @SuppressWarnings("unchecked")
    List<List<Map<String, Object>>> rows(String design, String zone, Map<String, Object> model) {
        Map<String, Object> fields = (Map<String, Object>) model.getOrDefault("fields", Map.of());
        Map<String, Object> raw = (Map<String, Object>) model.getOrDefault("raw", Map.of());
        List<List<Map<String, Object>>> rows = new ArrayList<>();
        List<Map<String, Object>> row = new ArrayList<>();
        double used = 0;
        for (Map<String, Object> block : blocks(parse(design), zone)) {
            if (!applies(block.get("print_if"), raw)) continue;
            Map<String, Object> view = view(block, fields, model);
            if (view == null) continue;
            double width = WIDTHS.getOrDefault(text(block, "width"), 1.0);
            boolean alone = "page_break".equals(view.get("type"));
            if (!row.isEmpty() && (alone || used + width > 1.001)) {
                rows.add(row);
                row = new ArrayList<>();
                used = 0;
            }
            view.put("width", BigDecimal.valueOf(width * 100).setScale(2, RoundingMode.DOWN).stripTrailingZeros().toPlainString());
            row.add(view);
            used += alone ? 1 : width;
        }
        if (!row.isEmpty()) rows.add(row);
        return rows;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> view(Map<String, Object> block, Map<String, Object> fields, Map<String, Object> model) {
        String type = text(block, "type");
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("type", type);
        view.put("align", Set.of("center", "right").contains(text(block, "align")) ? text(block, "align") : "left");
        view.put("label", !Boolean.FALSE.equals(block.get("label")));
        boolean hideEmpty = Boolean.TRUE.equals(block.get("hide_empty"));
        view.put("boxed", Boolean.TRUE.equals(block.get("boxed")));
        switch (type) {
            case "field" -> {
                Map<String, Object> field = (Map<String, Object>) fields.get(text(block, "field"));
                if (field == null || (hideEmpty && blank(field))) return null;
                view.put("field", field);
            }
            case "fields" -> {
                List<Object> picked = new ArrayList<>();
                for (Object name : list(block, "fields")) {
                    Map<String, Object> field = (Map<String, Object>) fields.get(String.valueOf(name));
                    if (field != null && !(hideEmpty && blank(field))) picked.add(field);
                }
                if (picked.isEmpty()) return null;
                int columns = Math.max(1, Math.min(3, block.get("columns") instanceof Number n ? n.intValue() : 2));
                List<List<Object>> lines = new ArrayList<>();
                for (int i = 0; i < picked.size(); i += columns) lines.add(picked.subList(i, Math.min(picked.size(), i + columns)));
                view.put("lines", lines);
                view.put("columns", columns);
            }
            case "table" -> {
                Map<String, Object> field = (Map<String, Object>) fields.get(text(block, "field"));
                if (field == null || !(field.get("table") instanceof Map<?, ?> table)) return null;
                List<Object> chosen = list(block, "columns");
                List<Object> columns = new ArrayList<>();
                List<Object> source = (List<Object>) (chosen.isEmpty() ? table.get("columns") : (table.get("available") != null ? table.get("available") : table.get("columns")));
                for (Object column : source) {
                    if (chosen.isEmpty() || chosen.contains(((Map<String, Object>) column).get("fieldname"))) columns.add(column);
                }
                if (columns.isEmpty()) return null;
                if (hideEmpty && ((List<?>) table.get("rows")).isEmpty()) return null;
                view.put("field", field);
                view.put("columns", columns);
                view.put("totals", !Boolean.FALSE.equals(block.get("totals")));
            }
            case "text" -> view.put("html", PrintModel.clean(fill(text(block, "text"), model)));
            // Printed by the layout's template engine, with the same model and limits as the Body template.
            case "html" -> view.put("template", text(block, "html"));
            case "heading" -> {
                view.put("text", plain(fill(text(block, "text"), model)));
                view.put("level", Math.max(1, Math.min(3, block.get("level") instanceof Number n ? n.intValue() : 2)));
            }
            case "image" -> {
                String source;
                if (text(block, "field").isEmpty()) {
                    source = String.valueOf(((Map<String, Object>) model.getOrDefault("branding", Map.of())).getOrDefault("logo", ""));
                } else {
                    Map<String, Object> field = (Map<String, Object>) fields.get(text(block, "field"));
                    source = field == null ? "" : String.valueOf(field.getOrDefault("image", ""));
                }
                if (source.isBlank()) return null;
                view.put("image", source);
                view.put("height", Math.max(5, Math.min(120, block.get("height") instanceof Number n ? n.intValue() : 20)));
            }
            case "approvals" -> {
                List<Map<String, Object>> decisions = (List<Map<String, Object>>) model.getOrDefault("approvals", List.of());
                if (!Boolean.TRUE.equals(block.get("history"))) {
                    int latest = decisions.stream().mapToInt(row -> (Integer) row.get("revision")).max().orElse(0);
                    decisions = decisions.stream().filter(row -> (Integer) row.get("revision") == latest).toList();
                }
                if (decisions.isEmpty() && hideEmpty) return null;
                view.put("decisions", decisions);
                view.put("reasons", decisions.stream().anyMatch(row -> !String.valueOf(row.get("reason")).isBlank()));
            }
            case "barcode" -> {
                String value;
                if (text(block, "field").isEmpty()) {
                    value = plain(fill(text(block, "text"), model));
                } else {
                    Object raw = ((Map<String, Object>) model.getOrDefault("raw", Map.of())).get(text(block, "field"));
                    value = raw == null ? "" : String.valueOf(raw);
                }
                if (value.isBlank()) return null;
                view.put("format", text(block, "format").isEmpty() ? "qr" : text(block, "format"));
                view.put("value", value);
                view.put("size", Math.max(5, Math.min(160, block.get("size") instanceof Number n ? n.intValue() : 30)));
                view.put("height", Math.max(5, Math.min(80, block.get("height") instanceof Number n ? n.intValue() : 15)));
                view.put("show_value", Boolean.TRUE.equals(block.get("show_value")) || Integer.valueOf(1).equals(block.get("show_value")));
            }
            case "signoff" -> {
                List<String> lines = text(block, "lines").lines().map(String::trim).filter(line -> !line.isEmpty()).limit(6).toList();
                view.put("lines", lines.isEmpty() ? List.of("Signed") : lines);
                view.put("date", !Boolean.FALSE.equals(block.get("date")));
            }
            case "spacer" -> view.put("height", Math.max(1, Math.min(100, block.get("height") instanceof Number n ? n.intValue() : 6)));
            default -> { }
        }
        return view;
    }

    /** A starter design from the document's form: each section's heading, its fields in its columns, and its tables. */
    String fromForm(String documentType) {
        BResourceDefinition definition = registry.getRequired(documentType);
        Set<String> secrets = new HashSet<>();
        Set<String> stored = new HashSet<>();
        definition.fields().forEach(field -> {
            stored.add(field.fieldname());
            if (field.fieldtype() == BFieldType.SECRET) secrets.add(field.fieldname());
        });
        JsonNode schema = authoring.findWithCustomizations(documentType).map(BaobabDocumentAuthoringRecord::vantSchema).orElse(null);
        List<Map<String, Object>> body = new ArrayList<>();
        List<Map.Entry<String, JsonNode>> parts = new ArrayList<>();
        if (schema != null) {
            for (JsonNode step : schema.path("steps")) for (JsonNode section : step.path("sections")) parts.add(Map.entry(step.path("title").asString(""), section));
            if (parts.isEmpty()) for (JsonNode section : schema.path("sections")) parts.add(Map.entry("", section));
        }
        String lastStep = "";
        for (Map.Entry<String, JsonNode> part : parts) {
            JsonNode section = part.getValue();
            if (section.path("hidden").asBoolean(false) || section.path("print_hide").asBoolean(false)) continue;
            List<String> plain = new ArrayList<>();
            List<String> tables = new ArrayList<>();
            int columns = 0;
            for (JsonNode column : section.path("columns")) {
                columns++;
                for (JsonNode field : column.path("fields")) {
                    String name = field.path("fieldname").asString("");
                    String type = field.path("fieldtype").asString("").toLowerCase(Locale.ROOT);
                    if (name.isEmpty() || secrets.contains(name) || field.path("hidden").asBoolean(false)
                            || field.path("print_hide").asBoolean(false) || !stored.contains(name)
                            || Set.of("button", "password", "html").contains(type)) continue;
                    if (Set.of("table", "childtable", "jsontable").contains(type)) tables.add(name); else plain.add(name);
                }
            }
            if (plain.isEmpty() && tables.isEmpty()) continue;
            if (!part.getKey().isBlank() && !part.getKey().equals(lastStep)) body.add(Map.of("type", "heading", "text", part.getKey(), "level", 1));
            lastStep = part.getKey();
            String heading = section.path("label").asString("");
            if (!heading.isBlank()) body.add(Map.of("type", "heading", "text", heading, "level", 2));
            if (!plain.isEmpty()) body.add(Map.of("type", "fields", "fields", plain, "columns", Math.max(1, Math.min(3, columns))));
            for (String table : tables) body.add(Map.of("type", "table", "field", table));
        }
        return BaobabJsonUtils.toJson(Map.of("header", List.of(), "body", body, "footer", List.of()));
    }

    private static boolean applies(Object condition, Map<String, Object> raw) {
        if (!(condition instanceof Map<?, ?> rule)) return true;
        String field = String.valueOf(rule.get("field") == null ? "" : rule.get("field"));
        String op = String.valueOf(rule.get("op") == null ? "" : rule.get("op"));
        Object actual = raw.get(field);
        boolean set = actual != null && !String.valueOf(actual).isBlank();
        if (op.equals("is set")) return set;
        if (op.equals("is not set")) return !set;
        String expected = rule.get("value") == null ? "" : String.valueOf(rule.get("value"));
        String value = actual == null ? "" : String.valueOf(actual);
        BigDecimal left = number(value);
        BigDecimal right = number(expected);
        int compared = left != null && right != null ? left.compareTo(right) : value.compareToIgnoreCase(expected);
        return switch (op) {
            case "=" -> compared == 0;
            case "!=" -> compared != 0;
            case ">" -> compared > 0;
            case ">=" -> compared >= 0;
            case "<" -> compared < 0;
            case "<=" -> compared <= 0;
            default -> true;
        };
    }

    /**
     * Replaces {@code {{ field }}}, {@code {{ document.title }}}, {@code {{ printed.at }}} and a linked record's field,
     * {@code {{ project.client }}}, with the values, HTML-escaped.
     */
    @SuppressWarnings("unchecked")
    private static String fill(String text, Map<String, Object> model) {
        Map<String, Object> doc = (Map<String, Object>) model.getOrDefault("doc", Map.of());
        Matcher matcher = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            Object value;
            int dot = key.indexOf('.');
            if (dot > 0 && model.get(key.substring(0, dot)) instanceof Map<?, ?> group && Set.of("document", "printed").contains(key.substring(0, dot))) {
                value = group.get(key.substring(dot + 1));
            } else if (dot > 0) {
                value = walk(model.get("linked"), key.startsWith("linked.") ? key.substring(7) : key);
            } else {
                value = doc.containsKey(key) ? doc.get(key) : matcher.group();
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(HtmlUtils.htmlEscape(value == null ? "" : String.valueOf(value))));
        }
        matcher.appendTail(out);
        return out.toString().replace("\n", "<br>");
    }

    /** The value at {@code path} in nested maps; empty when there is none. */
    private static Object walk(Object at, String path) {
        for (String part : path.split("\\.")) {
            at = at instanceof Map<?, ?> map ? map.get(part) : null;
        }
        return at instanceof Map<?, ?> ? "" : at == null ? "" : at;
    }

    private static String plain(String html) {
        return HtmlUtils.htmlUnescape(Jsoup.parse(html).text());
    }

    private static boolean blank(Map<String, Object> field) {
        if (field.get("table") instanceof Map<?, ?> table) return ((List<?>) table.get("rows")).isEmpty();
        return !field.containsKey("image") && !field.containsKey("html") && String.valueOf(field.getOrDefault("value", "")).isBlank()
                && String.valueOf(field.getOrDefault("code", "")).isBlank();
    }

    private static BigDecimal number(String value) {
        try {
            return value.isBlank() ? null : new BigDecimal(value.trim().replace(",", ""));
        } catch (NumberFormatException notNumber) {
            return null;
        }
    }

    private static Map<String, Object> parse(String design) {
        try {
            Map<String, Object> parsed = BaobabJsonUtils.toMap(design);
            if (parsed == null) throw invalid("The design is not a JSON object with header, body and footer.");
            return parsed;
        } catch (BaobabPrintException known) {
            throw known;
        } catch (RuntimeException notJson) {
            throw invalid("The design is not valid JSON.");
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> blocks(Map<String, Object> design, String zone) {
        Object value = design.get(zone);
        if (value == null) return List.of();
        if (!(value instanceof List<?> list)) throw invalid(capital(zone) + ": a list of blocks.");
        List<Map<String, Object>> blocks = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?>)) throw invalid(capital(zone) + ": each block is an object with a type.");
            blocks.add((Map<String, Object>) item);
        }
        return blocks;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Map<String, Object> block, String key) {
        return block.get(key) instanceof List<?> list ? (List<Object>) list : List.of();
    }

    private static String text(Map<String, Object> block, String key) {
        Object value = block.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String capital(String zone) {
        return zone.substring(0, 1).toUpperCase(Locale.ROOT) + zone.substring(1);
    }

    private static BaobabPrintException invalid(String message) {
        return new BaobabPrintException(BaobabPrintException.Reason.INVALID_LAYOUT, message);
    }
}
