package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiExecution;
import com.baobab.core.Baobab;
import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.api.AuthorizedDocumentWriter;
import com.baobab.server.api.BaobabListFilters;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.*;

import static com.baobab.server.ai.tools.AiSchemas.*;

/**
 * Reading and changing records as the user, through the same checks as the document API: role permissions, record
 * scopes, field policies, validation, unique fields, hooks and Version history. Every tool here asks the user first.
 */
@Configuration
public class RecordTools {
    static final int MAX_ROWS = 50;

    private static Map<String, Object> filtersSchema() {
        return Map.of("type", "array", "description", "Filters as [field, operator, value]. Operators: =, !=, >, >=, <, <=, "
                + "like (ignores case, % matches anything), in (a list), is with 'set' or 'not set', and on trees descendant of / "
                + "descendant of or self with a record's name (on the tree's name field or a Link to a tree).",
                "items", Map.of("type", "array"));
    }

    @Bean
    BaobabAiTool searchRecordsTool(AiRecords records, BaobabListFilters filters, AuthorizedDocumentWriter writer,
                                   DocumentService<BaobabDocument> documents) {
        return new BaobabAiTool() {
            public String name() { return "search_records"; }
            public String description() {
                return "Find records of a document type the user can read. Returns at most 50 records and the total that "
                        + "match. Call describe_document_type first to know the field names.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("document_type"), "document_type", string("Document type name"),
                        "filters", filtersSchema(), "order_by", string("Field to sort by"),
                        "order", string("asc or desc"), "limit", integer("1-50, default 20"), "offset", integer("Skip this many"));
            }
            public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
                String type = requireText(input, "document_type");
                return BaobabAiApproval.read(type, "Read " + type + " records" + describeFilters(filters, type, input)
                        + describeOrder(input));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireReadable(requireText(input, "document_type"));
                List<FilterCriterion> criteria = new ArrayList<>(filters.parse(type, filtersJson(input)));
                rejectHidden(records, type, criteria, text(input, "order_by"));
                criteria.addAll(writer.conditions(type, criteria));
                ListOrder order = filters.order(type, text(input, "order_by"), text(input, "order"));
                int limit = Math.max(1, number(input, "limit", 20, MAX_ROWS));
                List<Map<String, Object>> rows = documents.getList(type, criteria, order, limit, number(input, "offset", 0, 100_000))
                        .stream().map(document -> records.view(type, document)).toList();
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("records", rows);
                documents.count(type, criteria).ifPresent(total -> result.put("total", total));
                return result;
            }
        };
    }

    @Bean
    BaobabAiTool countRecordsTool(AiRecords records, BaobabListFilters filters, AuthorizedDocumentWriter writer,
                                  DocumentService<BaobabDocument> documents) {
        return new BaobabAiTool() {
            public String name() { return "count_records"; }
            public String description() { return "Count records of a document type that match filters, without reading them."; }
            public Map<String, Object> inputSchema() {
                return object(List.of("document_type"), "document_type", string("Document type name"), "filters", filtersSchema());
            }
            public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
                String type = requireText(input, "document_type");
                return BaobabAiApproval.read(type, "Count " + type + " records" + describeFilters(filters, type, input));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireReadable(requireText(input, "document_type"));
                List<FilterCriterion> criteria = new ArrayList<>(filters.parse(type, filtersJson(input)));
                rejectHidden(records, type, criteria, null);
                criteria.addAll(writer.conditions(type, criteria));
                return Map.of("count", documents.count(type, criteria).orElse(0));
            }
        };
    }

    @Bean
    BaobabAiTool readRecordTool(AiRecords records, AuthorizedDocumentWriter writer) {
        return new BaobabAiTool() {
            public String name() { return "read_record"; }
            public String description() { return "Read one record by document type and name."; }
            public Map<String, Object> inputSchema() {
                return object(List.of("document_type", "name"), "document_type", string("Document type name"), "name", string("Record name"));
            }
            public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
                String type = requireText(input, "document_type");
                return BaobabAiApproval.read(type, "Read " + type + " " + requireText(input, "name"));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireReadable(requireText(input, "document_type"));
                String name = requireText(input, "name");
                writer.require(type, "READ");
                return records.view(type, writer.find(type, name).orElseThrow(() -> new BaobabNotFoundException(type, name)));
            }
        };
    }

    @Bean
    BaobabAiTool createRecordTool(AiRecords records, AuthorizedDocumentWriter writer) {
        return new BaobabAiTool() {
            public String name() { return "create_record"; }
            public String description() {
                return "Create a record with the given field values, as the user. The user sees the values and must allow it.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("document_type", "values"), "document_type", string("Document type name"),
                        "values", anyObject("Field values by fieldname"));
            }
            public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireWritable(requireText(input, "document_type"));
                records.writable(type, map(input, "values")); // refused before the user is asked, not after
                Map<String, Object> changes = new LinkedHashMap<>();
                map(input, "values").forEach((field, value) -> changes.put(field, change(null, value)));
                return BaobabAiApproval.write(type, "Create a " + type, changes);
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireWritable(requireText(input, "document_type"));
                BaobabDocument saved = writer.write(type, null, records.writable(type, map(input, "values")), null);
                return Map.of("created", saved.getName(), "record", records.view(type, saved));
            }
        };
    }

    @Bean
    BaobabAiTool updateRecordTool(AiRecords records, AuthorizedDocumentWriter writer, DocumentService<BaobabDocument> documents) {
        return new BaobabAiTool() {
            public String name() { return "update_record"; }
            public String description() {
                return "Change fields of one record, as the user. Send only the fields to change. The user sees the "
                        + "old and new values and must allow it.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("document_type", "name", "values"), "document_type", string("Document type name"),
                        "name", string("Record name"), "values", anyObject("Field values to change, by fieldname. A table replaces all its rows: "
                                + "send every row to keep, each existing row with its id, and new rows without one"));
            }
            public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireWritable(requireText(input, "document_type"));
                String name = requireText(input, "name");
                records.writable(type, map(input, "values")); // refused before the user is asked, not after
                // The card is about this record as it is now: it must exist, and its version is pinned, so the change is
                // refused if the record is changed, or deleted and made again, before the user allows it.
                BaobabDocument found = writer.find(type, name)
                        .orElseThrow(() -> new com.baobab.core.exception.BaobabValidationException(type + " " + name + " does not exist."));
                Map<String, Object> current = records.view(type, found);
                // Refuses before the card a table change that would erase rows holding values hidden from the assistant.
                // Checked on a copy, so the card never receives the hidden values put back into rows.
                records.keepHiddenRowValues(type, BaobabJsonUtils.toMap(BaobabJsonUtils.toJson(map(input, "values"))), found);
                Map<String, Object> changes = new LinkedHashMap<>();
                for (Map.Entry<String, Object> entry : map(input, "values").entrySet()) {
                    changes.put(entry.getKey(), change(current.get(entry.getKey()), entry.getValue()));
                }
                return BaobabAiApproval.write(type, "Update " + type + " " + name, changes).pinning(Map.of("expected", pin(found)));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireWritable(requireText(input, "document_type"));
                String name = requireText(input, "name");
                Map<String, Object> values = new LinkedHashMap<>(records.writable(type, map(input, "values")));
                requirePinned(writer, type, name, input);
                writer.find(type, name).ifPresent(stored -> records.keepHiddenRowValues(type, values, stored));
                BaobabDocument saved = writer.write(type, name, values, null);
                return Map.of("updated", saved.getName(), "record", records.view(type, saved));
            }
        };
    }

    @Bean
    BaobabAiTool deleteRecordTool(AiRecords records, AuthorizedDocumentWriter writer, DocumentService<BaobabDocument> documents) {
        return new BaobabAiTool() {
            public String name() { return "delete_record"; }
            public String description() { return "Delete one record, as the user. The user must allow it."; }
            public Map<String, Object> inputSchema() {
                return object(List.of("document_type", "name"), "document_type", string("Document type name"), "name", string("Record name"));
            }
            public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireWritable(requireText(input, "document_type"));
                String name = requireText(input, "name");
                BaobabDocument found = writer.find(type, name)
                        .orElseThrow(() -> new com.baobab.core.exception.BaobabValidationException(type + " " + name + " does not exist."));
                return BaobabAiApproval.write(type, "Delete " + type + " " + name, Map.of()).pinning(Map.of("expected", pin(found)));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireWritable(requireText(input, "document_type"));
                String name = requireText(input, "name");
                writer.require(type, "DELETE");
                requirePinned(writer, type, name, input);
                documents.delete(writer.requireDirect(type, name));
                return Map.of("deleted", name);
            }
        };
    }

    @Bean
    BaobabAiTool runDocumentMethodTool(AiRecords records, AuthorizedDocumentWriter writer, DocumentService<BaobabDocument> documents) {
        return new BaobabAiTool() {
            public String name() { return "run_document_method"; }
            public String description() {
                return "Run a server method an app opened to the assistant (listed as methods by describe_document_type), "
                        + "such as approve, on one record, as the user. The user must allow it.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("document_type", "name", "method"), "document_type", string("Document type name"),
                        "name", string("Record name"), "method", string("Method name"), "args", anyObject("Method arguments"));
            }
            public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireWritable(requireText(input, "document_type"));
                requireAssistantMethod(documents, type, requireText(input, "method"));
                String name = requireText(input, "name");
                // Like update and delete: only for a record that exists, and refused if it changes before the user allows.
                BaobabDocument found = writer.find(type, name)
                        .orElseThrow(() -> new com.baobab.core.exception.BaobabValidationException(type + " " + name + " does not exist."));
                return BaobabAiApproval.write(type, "Run " + requireText(input, "method") + " on " + type + " " + name,
                        new LinkedHashMap<>(map(input, "args"))).pinning(Map.of("expected", pin(found)));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireWritable(requireText(input, "document_type"));
                String name = requireText(input, "name");
                String method = requireText(input, "method");
                writer.requireClientMutation(type);
                requireAssistantMethod(documents, type, method);
                requirePinned(writer, type, name, input);
                BaobabDocument document = writer.requireDirect(type, name);
                Baobab.requirePermission(type, documents.requiredMethodPermission(type, method));
                Object result = documents.callWhitelistedMethod(method, document, map(input, "args"));
                return Map.of("result", result == null ? "done" : result);
            }
        };
    }

    private static void requireAssistantMethod(DocumentService<BaobabDocument> documents, String type, String method) {
        boolean opened;
        try {
            opened = documents.assistantMethods(type).containsKey(method);
        } catch (RuntimeException noService) {
            opened = false;
        }
        if (!opened) throw BaobabAiExecution.denied("run " + method + " on " + type + ", which its app has not opened to the assistant");
    }

    static Map<String, Object> change(Object before, Object after) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("before", before);
        change.put("after", after);
        return change;
    }

    private static String filtersJson(Map<String, Object> input) {
        Object value = input.get("filters");
        if (value == null) return null;
        return value instanceof String text ? text : BaobabJsonUtils.toJson(value);
    }

    /**
     * Refuses filters or a sort on fields hidden from the assistant. Works on the parsed criteria, so filters sent as
     * text or as a list, and conditions nested in any-of groups, are all checked the same way.
     */
    static void rejectHidden(AiRecords records, String type, List<FilterCriterion> criteria, String orderBy) {
        Set<String> hidden = records.hidden(type);
        if (orderBy != null && hidden.contains(orderBy.trim())) {
            throw new com.baobab.core.exception.BaobabValidationException("The assistant cannot sort by " + orderBy.trim() + ".");
        }
        for (String field : fieldsOf(criteria)) {
            if (hidden.contains(field)) {
                throw new com.baobab.core.exception.BaobabValidationException("The assistant cannot filter by " + field + ".");
            }
        }
    }

    private static List<String> fieldsOf(List<FilterCriterion> criteria) {
        List<String> fields = new ArrayList<>();
        for (FilterCriterion criterion : criteria) {
            if (criterion.operator() == com.baobab.core.persistence.SqlFilterOperator.ANY_OF) {
                criterion.groups().forEach(group -> fields.addAll(fieldsOf(group)));
            } else {
                fields.add(criterion.field());
            }
        }
        return fields;
    }

    /** The approval card's wording, from the same parsed criteria the query runs, so the card shows what is read. */
    private static String describeFilters(BaobabListFilters filters, String type, Map<String, Object> input) {
        List<FilterCriterion> criteria = filters.parse(type, filtersJson(input));
        if (criteria.isEmpty()) return "";
        StringJoiner joiner = new StringJoiner(", ", " where ", "");
        describe(criteria, joiner);
        return joiner.toString();
    }

    private static void describe(List<FilterCriterion> criteria, StringJoiner joiner) {
        for (FilterCriterion criterion : criteria) {
            if (criterion.operator() == com.baobab.core.persistence.SqlFilterOperator.ANY_OF) {
                StringJoiner any = new StringJoiner(" or ", "(", ")");
                for (List<FilterCriterion> group : criterion.groups()) {
                    StringJoiner inner = new StringJoiner(", ");
                    describe(group, inner);
                    any.add(inner.toString());
                }
                joiner.add(any.toString());
            } else {
                joiner.add(criterion.field() + " " + criterion.operator().sqlSymbol().toLowerCase(java.util.Locale.ROOT)
                        + " " + criterion.value());
            }
        }
    }

    private static String describeOrder(Map<String, Object> input) {
        String orderBy = text(input, "order_by");
        return orderBy == null || orderBy.isBlank() ? "" : ", sorted by " + orderBy.trim();
    }

    /** What a card pins about a record: which one it is and which version the user was shown. */
    static String pin(BaobabDocument document) {
        return document.getId() + "@" + (document.getVersion() == null ? 0L : document.getVersion());
    }

    /** Refuses the call unless the record is still the one, at the version, its card showed. */
    static void requirePinned(AuthorizedDocumentWriter writer, String type, String name, Map<String, Object> input) {
        Object expected = input.get("expected");
        if (expected == null) throw new com.baobab.core.exception.BaobabValidationException("This change has no card behind it. Ask the user again.");
        String now = writer.find(type, name).map(RecordTools::pin).orElse("missing");
        if (!expected.toString().equals(now))
            throw new com.baobab.core.exception.BaobabConflictException(type + " " + name + " changed since the user was asked. Ask again.");
    }
}
