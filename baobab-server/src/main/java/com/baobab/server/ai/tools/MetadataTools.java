package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.DocumentService;
import com.baobab.core.document.BaobabDocument;
import com.baobab.server.authoring.BaobabDocumentDefinitionService;
import tools.jackson.databind.JsonNode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.*;

import static com.baobab.server.ai.tools.AiSchemas.*;

/** What document types exist and how they are built. Only types the user can read; no record data. */
@Configuration
public class MetadataTools {
    private static final List<String> LAYOUT_KEYS = List.of("mandatory", "reqd", "read_only", "hidden", "depends_on",
            "mandatory_depends_on", "read_only_depends_on", "regex", "unique", "default", "in_list_view", "fetch_from", "description");

    @Bean
    BaobabAiTool listDocumentTypesTool(BaobabSecurityService security, BResourceRegistry registry) {
        return new BaobabAiTool() {
            public String name() { return "list_document_types"; }
            public String description() {
                return "List the document types the user can open, with label and module. Optionally filter by words.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of(), "query", string("Optional words to match in the name, label or module"));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String query = Optional.ofNullable(text(input, "query")).map(q -> q.toLowerCase(Locale.ROOT)).orElse(null);
                List<Map<String, Object>> types = new ArrayList<>();
                for (String type : security.visibleDocuments()) {
                    registry.find(type).ifPresent(definition -> {
                        String hay = (definition.resourceName() + " " + definition.resourceLabel() + " " + definition.module()).toLowerCase(Locale.ROOT);
                        if (query != null && Arrays.stream(query.split("\\s+")).noneMatch(hay::contains)) return;
                        types.add(Map.of("name", definition.resourceName(), "label", Objects.toString(definition.resourceLabel(), ""),
                                "module", Objects.toString(definition.module(), "")));
                    });
                }
                return Map.of("document_types", types);
            }
        };
    }

    @Bean
    BaobabAiTool describeDocumentTypeTool(AiRecords records, BResourceRegistry registry,
                                          BaobabDocumentDefinitionService definitions, BaobabSecurityService security,
                                          DocumentService<BaobabDocument> documents) {
        return new BaobabAiTool() {
            public String name() { return "describe_document_type"; }
            public String description() {
                return "Describe a document type: fields (type, options, required, unique, indexed, stored in a column "
                        + "or in additional_data JSONB), its form layout (sections, steps, section navigation, show-when "
                        + "rules, regex), table name, actions and server methods. Use it before filtering, writing, "
                        + "or advising on a form.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("document_type"), "document_type", string("Document type name, e.g. Task"));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireReadable(requireText(input, "document_type"));
                BResourceDefinition definition = registry.getRequired(type);
                Map<String, BFieldDefinition> visible = records.fields(type);
                List<Map<String, Object>> fields = new ArrayList<>();
                for (BFieldDefinition field : visible.values()) {
                    Map<String, Object> f = new LinkedHashMap<>();
                    f.put("fieldname", field.fieldname());
                    f.put("label", field.label());
                    f.put("type", field.fieldtype().name().toLowerCase(Locale.ROOT));
                    f.put("storage", field.storage().name().toLowerCase(Locale.ROOT));
                    if (field.required()) f.put("required", true);
                    if (field.unique()) f.put("unique", true);
                    if (field.indexed()) f.put("indexed", true);
                    if (field.options() != null && !field.options().isBlank()) f.put("options", field.options());
                    fields.add(f);
                }
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("name", definition.resourceName());
                result.put("label", definition.resourceLabel());
                result.put("module", definition.module());
                result.put("table", definition.tableName());
                result.put("core", definition.coreDocument());
                result.put("assistant_may_change", !definition.coreDocument());
                result.put("tenant_scoped", definition.tenantScoped());
                result.put("tracks_changes", definition.trackChanges());
                result.put("can_create", security.hasDocumentPermission(type, "CREATE"));
                result.put("can_write", security.hasDocumentPermission(type, "WRITE"));
                result.put("fields", fields);
                try {
                    result.put("methods", documents.assistantMethods(type));
                    result.put("actions", documents.declaredActions(type));
                } catch (RuntimeException ignored) {
                    // Documents without a service have no methods.
                }
                try {
                    result.put("layout", layout(definitions.resolveForRuntime(type), visible.keySet()));
                } catch (RuntimeException ignored) {
                    // Documents without an authoring form have no layout.
                }
                return result;
            }
        };
    }

    static Map<String, Object> layout(JsonNode form, Set<String> visible) {
        Map<String, Object> layout = new LinkedHashMap<>();
        layout.put("is_stepper", form.path("is_stepper").asBoolean(false));
        layout.put("is_tabbed", form.path("is_tabbed").asBoolean(false));
        layout.put("show_section_navigator", form.path("show_section_navigator").asBoolean(false));
        if (form.hasNonNull("client_script") && !form.path("client_script").asString("").isBlank()) layout.put("has_client_script", true);
        List<Map<String, Object>> sections = new ArrayList<>();
        if (form.path("steps").isArray() && form.path("steps").size() > 0) {
            for (JsonNode step : form.path("steps")) for (JsonNode section : step.path("sections")) sections.add(section(section, step.path("title").asString(null), visible));
        } else {
            for (JsonNode section : form.path("sections")) sections.add(section(section, null, visible));
        }
        layout.put("sections", sections);
        return layout;
    }

    private static Map<String, Object> section(JsonNode section, String step, Set<String> visible) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("label", section.path("label").asString(""));
        if (step != null) s.put("step", step);
        if (section.hasNonNull("depends_on")) s.put("depends_on", section.path("depends_on").asString(""));
        List<Map<String, Object>> fields = new ArrayList<>();
        for (JsonNode column : section.path("columns")) {
            for (JsonNode field : column.path("fields")) {
                String name = field.path("fieldname").asString("");
                if (!visible.contains(name) && !name.isEmpty() && !"Button".equals(field.path("fieldtype").asString(""))) continue;
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("fieldname", name);
                f.put("fieldtype", field.path("fieldtype").asString(""));
                f.put("label", field.path("label").asString(""));
                for (String key : LAYOUT_KEYS) {
                    JsonNode value = field.get(key);
                    if (value == null || value.isNull() || value.isBoolean() && !value.asBoolean(false) || value.isString() && value.asString("").isBlank()) continue;
                    f.put(key, value.isBoolean() ? value.asBoolean(false) : value.isNumber() ? value.numberValue() : value.asString(""));
                }
                fields.add(f);
            }
        }
        s.put("columns", section.path("columns").size());
        s.put("fields", fields);
        return s;
    }
}
