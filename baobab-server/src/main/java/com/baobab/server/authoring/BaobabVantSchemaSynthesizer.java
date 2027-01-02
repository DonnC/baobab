package com.baobab.server.authoring;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.List;

import com.baobab.core.utils.BaobabTextUtils;

import static com.baobab.core.utils.BaobabTextUtils.hasText;
import static com.baobab.core.utils.BaobabTextUtils.humanize;

@Component
public class BaobabVantSchemaSynthesizer {

    private static final String DEFAULT_INTRO_COLOR = "blue";
    private static final String DEFAULT_RESOURCE_TYPE = "document";
    private static final String DEFAULT_SAVE_LABEL = "Save Draft";
    private static final String DEFAULT_SUBMIT_LABEL = "Save";
    private static final String DEFAULT_LINK_DATA_SOURCE = "/api/core/document/%s/options";
    private static final String DEFAULT_LINK_SEARCH_PARAM = "q";
    private static final String DEFAULT_LINK_LIMIT_PARAM = "limit";
    private static final String DEFAULT_LINK_RESULTS_PATH = "items";

    private final ObjectMapper objectMapper;
    private final BResourceRegistry resourceRegistry;

    public BaobabVantSchemaSynthesizer(ObjectMapper objectMapper, BResourceRegistry resourceRegistry) {
        this.objectMapper = objectMapper;
        this.resourceRegistry = resourceRegistry;
    }

    public JsonNode synthesize(BResourceDefinition definition) {
        ObjectNode document = objectMapper.createObjectNode();
        document.put("name", definition.resourceName());
        if (hasText(definition.module())) {
            document.put("module", definition.module());
        }
        document.put("description", definition.resourceLabel());
        document.put("version", "1");
        document.put("is_child_table", isChildDocument(definition));
        document.put("is_stepper", false);
        document.put("is_tabbed", false);
        document.put("show_section_navigator", false);
        document.put("intro_color", DEFAULT_INTRO_COLOR);

        ObjectNode metadata = document.putObject("metadata");
        metadata.put("resource_type", DEFAULT_RESOURCE_TYPE);
        metadata.put("resource_label", definition.resourceLabel());
        metadata.put("tenant_scoped", definition.tenantScoped());
        metadata.put("track_changes", definition.trackChanges());
        metadata.put("user_cannot_create", definition.userCannotCreate());
        metadata.put("virtual_document", definition.virtualDocument());
        if (definition.trackViews()) {
            metadata.put("track_views", true);
        }
        if (definition.single()) {
            metadata.put("single", true);
        }
        if (definition.submittable()) {
            metadata.put("submittable", true);
        }
        if (definition.isTree()) {
            metadata.set("tree", objectMapper.valueToTree(definition.tree()));
        }
        if (!definition.indexes().isEmpty()) {
            metadata.set("indexes", objectMapper.valueToTree(definition.indexes()));
        }
        if (hasText(definition.autoname())) {
            metadata.put("autoname", definition.autoname());
        }
        if (hasText(definition.persistenceAdapter())) {
            metadata.put("persistence_adapter", definition.persistenceAdapter());
        }

        ArrayNode sections = document.putArray("sections");
        ObjectNode section = sections.addObject();
        section.put("id", "generated_main");
        section.put("label", "Main");
        section.put("description", "");
        section.put("columns_count", 2);
        ArrayNode columns = section.putArray("columns");
        ObjectNode left = columns.addObject();
        left.put("id", "generated_left");
        ArrayNode leftFields = left.putArray("fields");
        ObjectNode right = columns.addObject();
        right.put("id", "generated_right");
        ArrayNode rightFields = right.putArray("fields");

        List<BFieldDefinition> fields = definition.fields() == null ? List.of() : definition.fields();
        for (int index = 0; index < fields.size(); index++) {
            ObjectNode target = (index % 2 == 0 ? leftFields : rightFields).addObject();
            writeField(target, fields.get(index));
        }

        ObjectNode actions = document.putObject("actions");
        ObjectNode save = actions.putObject("save");
        save.put("label", DEFAULT_SAVE_LABEL);
        save.put("visible", true);
        save.put("type", "secondary");
        ObjectNode submit = actions.putObject("submit");
        submit.put("label", DEFAULT_SUBMIT_LABEL);
        submit.put("visible", true);
        submit.put("type", "primary");
        return document;
    }

    private void writeField(ObjectNode target, BFieldDefinition field) {
        target.put("id", hasText(field.fieldId()) ? field.fieldId() : field.fieldname());
        target.put("fieldname", field.fieldname());
        target.put("fieldtype", toVantFieldType(field));
        target.put("label", hasText(field.label()) ? field.label() : humanize(field.fieldname()));
        if (field.required()) {
            target.put("mandatory", true);
        }
        if (field.inListView()) {
            target.put("in_list_view", true);
        }
        if (field.defaultValue() != null) {
            target.set("default", objectMapper.valueToTree(field.defaultValue()));
        }
        if (hasText(field.options())) {
            target.put("options", field.options());
        } else if (field.fieldtype() == BFieldType.SELECT) {
            target.put("options", "");
        }
        if (field.storage() == FieldStorage.JSONB
                && field.fieldtype() != BFieldType.LINK
                && field.fieldtype() != BFieldType.TABLE) {
            target.put("virtual", true);
        }
        if (hasText(field.fetchFrom())) {
            target.put("fetch_from", field.fetchFrom());
        }
        if (field.noCopy()) {
            target.put("no_copy", true);
        }
        if (field.indexed()) {
            target.put("indexed", true);
        }
        if (field.fieldtype() == BFieldType.LINK) {
            writeLinkConfig(target, field);
        }
    }

    private String toVantFieldType(BFieldDefinition field) {
        return switch (field.fieldtype()) {
            case DATA -> "Data";
            case SECRET -> "Password";
            case SELECT -> "Select";
            case INT -> "Int";
            case FLOAT -> "Float";
            case CURRENCY -> "Currency";
            case PERCENT -> "Percent";
            case DURATION -> "Duration";
            case DATE -> "Date";
            case DATETIME -> "Datetime";
            case LINK -> "Link";
            case BOOLEAN, CHECK -> "Check";
            case TABLE -> "ChildTable";
            case TEXT, TEXTEDITOR -> "Text";
            case MULTISELECT -> "MultiSelect";
            default -> "Data";
        };
    }

    private boolean isChildDocument(BResourceDefinition definition) {
        return resourceRegistry.listAll().stream()
                .flatMap(resource -> resource.fields().stream())
                .filter(field -> field.fieldtype() == BFieldType.TABLE)
                .map(BFieldDefinition::options)
                .filter(BaobabTextUtils::hasText)
                .anyMatch(definition.resourceName()::equals);
    }

    private void writeLinkConfig(ObjectNode target, BFieldDefinition field) {
        ObjectNode baobab = target.putObject("baobab");
        baobab.put("virtual", false);
        baobab.put("index", field.indexed());

        ObjectNode linkConfig = target.putObject("link_config");
        String optionTarget = hasText(field.options()) ? field.options() : "Document";
        linkConfig.put("data_source", DEFAULT_LINK_DATA_SOURCE.formatted(optionTarget));
        ObjectNode mapping = linkConfig.putObject("mapping");
        mapping.put("id", "id");
        mapping.put("title", "title");
        mapping.put("description", "description");
        linkConfig.put("method", "GET");
        linkConfig.put("search_param", DEFAULT_LINK_SEARCH_PARAM);
        linkConfig.put("limit_param", DEFAULT_LINK_LIMIT_PARAM);
        linkConfig.put("results_path", DEFAULT_LINK_RESULTS_PATH);
        linkConfig.put("cache", true);
        linkConfig.put("min_query_length", 0);
        linkConfig.put("page_size", 20);
        if (field.linkFilters() != null) {
            ObjectNode filters = linkConfig.putObject("filters");
            field.linkFilters().forEach((name, value) -> filters.putPOJO(name, value));
        }
    }

}
