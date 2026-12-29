package com.baobab.server.workflow;

import com.baobab.core.schema.BaobabExtractedSchemaContract;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.Optional;

/**
 * The part of a form a workflow owns: an Approval section, shipped locked, holding the state field. Forms and the
 * builder get it from here; a design save drops it again, so nobody can move, rename or remove it.
 */
@Component
public class WorkflowForm {
    static final String SECTION = "baobab_workflow";

    private final WorkflowCatalog catalog;

    WorkflowForm(WorkflowCatalog catalog) {
        this.catalog = catalog;
    }

    /** Whether a workflow governs the type; cheap, from memory. */
    public boolean governs(String documentType) {
        return catalog.involves(documentType);
    }

    /**
     * The form as people fill it in: tracking on, and the Approval section first but hidden, since the banner and the
     * buttons above the form already say where the request is. Scripts and lists still read the state field.
     * Unchanged without a workflow.
     */
    public JsonNode present(String documentType, JsonNode schema) {
        return present(documentType, schema, false);
    }

    /** The form in the builder: the same, with the Approval section shown, locked, so designers see the state field. */
    public JsonNode presentToBuilder(String documentType, JsonNode schema) {
        return present(documentType, schema, true);
    }

    private JsonNode present(String documentType, JsonNode schema, boolean builder) {
        Optional<String> stateField = catalog.stateField(documentType);
        if (stateField.isEmpty() || !(schema instanceof ObjectNode object)) return schema;
        ObjectNode copy = object.deepCopy();
        withoutSystemParts(copy, stateField.get());
        JsonNode metadata = copy.get("metadata");
        ObjectNode settings = metadata instanceof ObjectNode node ? node : copy.putObject("metadata");
        settings.put("track_changes", true);
        settings.put("track_views", true);
        ArrayNode sections = firstSections(copy);
        if (sections != null) sections.insert(0, section(copy, stateField.get(), builder));
        saveNotSubmit(copy);
        return copy;
    }

    /**
     * The form's own button only saves; the workflow's Submit sends the request on. So a form still showing the default
     * "Submit" label says "Save", and nobody sees two Submit buttons. A label the designer chose is kept.
     */
    private static void saveNotSubmit(ObjectNode form) {
        JsonNode actions = form.get("actions");
        ObjectNode all = actions instanceof ObjectNode node ? node : form.putObject("actions");
        JsonNode submit = all.get("submit");
        ObjectNode button = submit instanceof ObjectNode node ? node : all.putObject("submit");
        String label = button.path("label").asString("");
        if (label.isBlank() || label.equalsIgnoreCase("Submit")) button.put("label", "Save");
    }

    /** A design as saved: without the Approval section or the state field, which the workflow supplies. */
    public JsonNode strip(String documentType, JsonNode schema) {
        Optional<String> stateField = catalog.stateField(documentType);
        if (stateField.isEmpty() || !(schema instanceof ObjectNode object)) return schema;
        ObjectNode copy = object.deepCopy();
        withoutSystemParts(copy, stateField.get());
        return copy;
    }

    public BaobabExtractedSchemaContract strip(String documentType, BaobabExtractedSchemaContract contract) {
        Optional<String> stateField = catalog.stateField(documentType);
        if (stateField.isEmpty() || contract == null) return contract;
        return contract.withFields(contract.fields().stream().filter(field -> !stateField.get().equals(field.fieldname())).toList());
    }

    private static ObjectNode section(ObjectNode form, String stateField, boolean builder) {
        ObjectNode section = form.objectNode();
        section.put("id", SECTION);
        section.put("label", WorkflowFields.LABEL);
        if (builder) {
            section.put("description", "Kept by the workflow and hidden on the form, where the banner shows the state.");
        } else {
            section.put("hidden", true);
        }
        section.put("columns_count", 1);
        section.put("locked", true);
        ObjectNode column = section.putArray("columns").addObject();
        column.put("id", SECTION + "_column");
        ObjectNode field = column.putArray("fields").addObject();
        field.put("id", SECTION + "_" + stateField);
        field.put("fieldname", stateField);
        field.put("fieldtype", "Data");
        field.put("label", WorkflowFields.LABEL);
        field.put("read_only", true);
        field.put("locked", true);
        field.put("in_list_view", true);
        return section;
    }

    /** Removes an earlier Approval section and the state field wherever a design put it. */
    private static void withoutSystemParts(ObjectNode form, String stateField) {
        clean(form.get("sections"), stateField);
        JsonNode steps = form.get("steps");
        if (steps != null && steps.isArray()) steps.forEach(step -> clean(step.get("sections"), stateField));
    }

    private static void clean(JsonNode sections, String stateField) {
        if (!(sections instanceof ArrayNode list)) return;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (SECTION.equals(list.get(i).path("id").asString(""))) {
                list.remove(i);
                continue;
            }
            for (JsonNode column : list.get(i).path("columns")) {
                if (!(column.get("fields") instanceof ArrayNode fields)) continue;
                for (int f = fields.size() - 1; f >= 0; f--) {
                    if (stateField.equals(fields.get(f).path("fieldname").asString(""))) fields.remove(f);
                }
            }
        }
    }

    private static ArrayNode firstSections(ObjectNode form) {
        if (form.path("is_stepper").asBoolean(false) && form.get("steps") instanceof ArrayNode steps && !steps.isEmpty()
                && steps.get(0).get("sections") instanceof ArrayNode sections) {
            return sections;
        }
        return form.get("sections") instanceof ArrayNode sections ? sections : form.putArray("sections");
    }
}
