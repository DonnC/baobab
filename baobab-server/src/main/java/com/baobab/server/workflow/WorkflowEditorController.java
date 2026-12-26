package com.baobab.server.workflow;

import com.baobab.core.document.Workflow;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.WorkflowService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.workflow.BaobabWorkflows;
import com.baobab.core.workflow.WorkflowDefinition;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the Workflow form's guided editor needs, in one narrow read: the documents the caller may set workflows up for,
 * role names, the chosen document's fields and the installed app rules. Also Try it, which walks a saved draft with
 * sample values and touches no record.
 */
@RestController
@RequestMapping("/api/workflow/editor")
class WorkflowEditorController {
    static final int MAX_ROLES = 500;

    private final BResourceRegistry registry;
    private final BaobabSecurityService security;
    private final WorkflowSetup setup;
    private final WorkflowCatalog catalog;
    private final WorkflowQueries queries;
    private final WorkflowService workflows;
    private final com.baobab.core.service.GenericDocumentService documents;

    WorkflowEditorController(BResourceRegistry registry, BaobabSecurityService security, WorkflowSetup setup, WorkflowCatalog catalog,
            WorkflowQueries queries, WorkflowService workflows, com.baobab.core.service.GenericDocumentService documents) {
        this.documents = documents;
        this.registry = registry;
        this.security = security;
        this.setup = setup;
        this.catalog = catalog;
        this.queries = queries;
        this.workflows = workflows;
    }

    record Choice(String name, String label) {}

    record FieldChoice(String fieldname, String label, String fieldtype, @Nullable String options) {}

    record Options(@JsonProperty("document_types") List<Choice> documentTypes, List<String> roles, List<FieldChoice> fields,
            Map<String, List<String>> rules, @JsonProperty("roles_capped") boolean rolesCapped,
            @JsonProperty("rule_help") Map<String, WorkflowCatalog.RuleHelp> ruleHelp) {}

    @GetMapping("/options")
    Options options(@RequestParam(required = false) String document) {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.WORKFLOW, "read"))
            throw new BaobabPermissionDeniedException("You may not set up workflows.");
        Set<String> children = new HashSet<>();
        for (BResourceDefinition definition : registry.listAll())
            for (BFieldDefinition field : definition.fields())
                if (field.fieldtype() == BFieldType.TABLE && field.options() != null) children.add(field.options());
        List<Choice> types = new ArrayList<>();
        for (BResourceDefinition definition : registry.listAll()) {
            String name = definition.resourceName();
            if (children.contains(name) || !security.hasDocumentPermission(name, WorkflowSetup.ACTION) || !setup.allows(name)) continue;
            types.add(new Choice(name, definition.resourceLabel() == null ? name : definition.resourceLabel()));
        }
        types.sort(Comparator.comparing(Choice::label, String.CASE_INSENSITIVE_ORDER));

        List<String> roles = List.of();
        if (security.hasDocumentPermission(BaobabConstants.Resources.ROLE, "read"))
            roles = documents.getList(BaobabConstants.Resources.ROLE, List.of(), ListOrder.ascending("role_name"), MAX_ROLES + 1, 0).stream()
                    .map(role -> String.valueOf(role.fieldValue("role_name"))).toList();
        boolean capped = roles.size() > MAX_ROLES;
        if (capped) roles = roles.subList(0, MAX_ROLES);

        List<FieldChoice> fields = new ArrayList<>();
        if (document != null && !document.isBlank() && security.hasDocumentPermission(document, "read"))
            registry.find(document).ifPresent(definition -> {
                for (BFieldDefinition field : definition.fields())
                    if (field.fieldtype() != BFieldType.TABLE)
                        fields.add(new FieldChoice(field.fieldname(), field.label() == null ? field.fieldname() : field.label(),
                                field.fieldtype().name().toLowerCase(), field.fieldtype() == BFieldType.LINK ? field.options() : null));
            });
        return new Options(types, roles, fields, catalog.ruleNames(document), capped, catalog.ruleHelp(document));
    }

    record StatusRequest(String status, boolean replace) {}

    record StatusResult(String status, @org.jspecify.annotations.Nullable String disabled) {}

    /**
     * Publishes, disables or enables a saved workflow. With {@code replace}, the workflow already published for the
     * same document is disabled first, so an administrator switches over in one step.
     */
    @PostMapping("/{name}/status")
    StatusResult status(@PathVariable String name, @RequestBody StatusRequest request) {
        return new StatusResult(request.status(), setup.changeStatus(name, request.status(), request.replace()));
    }

    record CompileRequest(String workflow_name, String document_type, String description, Object steps, Object approvers, Object moves,
            tools.jackson.databind.JsonNode definition) {}

    record TablesRequest(tools.jackson.databind.JsonNode definition) {}

    /** The guided tables for a JSON definition, so switching to Guided shows them at once; saves nothing. */
    @PostMapping("/tables")
    WorkflowSetup.GuidedTables tables(@RequestBody TablesRequest request) {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.WORKFLOW, "read"))
            throw new BaobabPermissionDeniedException("You may not set up workflows.");
        return setup.tables(request.definition());
    }

    /** What unsaved guided tables compile to (or a given definition reads as), with each move's meaning and any problems; saves nothing. */
    @PostMapping("/compile")
    WorkflowSetup.Compiled compile(@RequestBody CompileRequest request) {
        return setup.compile(request.workflow_name(), request.document_type(), request.description(), request.steps(), request.approvers(),
                request.moves(), request.definition());
    }

    record TryRequest(String workflow_name, String document_type, String description, Object steps, Object approvers, Object moves,
            tools.jackson.databind.JsonNode definition, Map<String, Object> values) {}

    /**
     * The path a record with these values would take through unsaved tables (or a given definition), so trying a
     * change never saves it.
     */
    @PostMapping("/try")
    BaobabWorkflows.Route tryUnsaved(@RequestBody TryRequest request) {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.WORKFLOW, "read"))
            throw new BaobabPermissionDeniedException("You may not set up workflows.");
        if (request.document_type() == null || !security.hasDocumentPermission(request.document_type(), "read"))
            throw new BaobabPermissionDeniedException("You may not read " + request.document_type() + ".");
        WorkflowSetup.Compiled compiled = setup.compile(request.workflow_name(), request.document_type(), request.description(), request.steps(),
                request.approvers(), request.moves(), request.definition());
        if (compiled.definition() == null || !compiled.problems().isEmpty())
            throw new BaobabValidationException("Fix these first: " + String.join("; ", compiled.problems()) + ".");
        WorkflowDefinition definition = catalog.parse(compiled.definition().toString());
        return queries.preview(definition, definition.document(), request.values() == null ? Map.of() : request.values());
    }

    /** The path a record with these values would take through this saved workflow, draft or not. */
    @PostMapping("/{name}/try")
    BaobabWorkflows.Route tryIt(@PathVariable String name, @RequestBody(required = false) Map<String, Object> values) {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.WORKFLOW, "read"))
            throw new BaobabPermissionDeniedException("You may not set up workflows.");
        Workflow row = workflows.getList(BaobabConstants.Resources.WORKFLOW,
                List.of(new FilterCriterion("name", SqlFilterOperator.EQ, name)), 1, 0).stream().findFirst()
                .orElseThrow(() -> new BaobabValidationException("Workflow " + name + " does not exist."));
        if (row.getDefinition() == null || row.getDefinition().isBlank())
            throw new BaobabValidationException("Save the workflow first.");
        if (!security.hasDocumentPermission(row.getDocumentType(), "read"))
            throw new BaobabPermissionDeniedException("You may not read " + row.getDocumentType() + ".");
        List<String> problems = catalog.validate(com.baobab.core.utils.BaobabJsonUtils.fromJson(row.getDefinition(), tools.jackson.databind.JsonNode.class));
        if (!problems.isEmpty()) throw new BaobabValidationException("Fix these first: " + String.join("; ", WorkflowWords.plain(problems)) + ".");
        WorkflowDefinition definition = catalog.parse(row.getDefinition());
        return queries.preview(definition, definition.document(), values == null ? Map.of() : values);
    }
}
