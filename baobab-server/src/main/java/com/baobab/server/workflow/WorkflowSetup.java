package com.baobab.server.workflow;

import com.baobab.core.document.Document;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.document.Workflow;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.WorkflowService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.workflow.WorkflowDefinition;
import org.jspecify.annotations.Nullable;
import com.baobab.server.authoring.BaobabDocumentDefinitionService;
import com.baobab.core.cache.BaobabCaches;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;

/**
 * The rules for Workflow records, whoever saves them. A person needs the {@code workflow} action on the document, and
 * the document must allow workflows. A Draft can change freely; publishing checks it in full and refuses while another
 * workflow is published for the document. A published, disabled or retired version never changes: only its status
 * moves between Published and Disabled. Only drafts can be deleted, so people can always go back.
 */
@Component
class WorkflowSetup {
    /** The action, on a document, that lets a person set up its workflows. Administrators grant it to roles of their choice. */
    static final String ACTION = "workflow";

    private final WorkflowCatalog catalog;
    private final WorkflowService workflows;
    private final BResourceRegistry registry;
    private final BaobabSecurityService security;
    private final BaobabDocumentDefinitionService definitions;
    private final BaobabCaches caches;
    private final ObjectMapper mapper;
    private final WorkflowEditor editor;

    private final com.baobab.core.service.GenericDocumentService documents;

    WorkflowSetup(WorkflowCatalog catalog, WorkflowService workflows, BResourceRegistry registry, BaobabSecurityService security,
            BaobabDocumentDefinitionService definitions, BaobabCaches caches, ObjectMapper mapper, WorkflowEditor editor,
            com.baobab.core.service.GenericDocumentService documents, HookManager hooks) {
        this.documents = documents;
        this.editor = editor;
        this.catalog = catalog;
        this.workflows = workflows;
        this.registry = registry;
        this.security = security;
        this.definitions = definitions;
        this.caches = caches;
        this.mapper = mapper;
        hooks.registerSystemHook(HookEvent.BEFORE_SAVE, this::beforeSave);
        hooks.registerSystemHook(HookEvent.AFTER_SAVE, this::afterSave);
        hooks.registerSystemHook(HookEvent.BEFORE_DELETE, this::beforeDelete);
    }

    /**
     * Whether a document type may have workflows: its form's {@code allow_workflow} setting when set; otherwise every
     * app document may, and the framework's own documents may not.
     */
    boolean allows(String documentType) {
        BResourceDefinition definition = registry.find(documentType).orElse(null);
        if (definition == null || definition.single() || definition.virtualDocument()) return false;
        JsonNode setting = definitions.resolveForRuntime(documentType).path("metadata").path("allow_workflow");
        if (setting.isBoolean()) return setting.asBoolean();
        return !"core".equalsIgnoreCase(definition.module());
    }

    private void beforeSave(Document document, HookContext context) {
        if (!(document instanceof Workflow row) || !BaobabConstants.Resources.WORKFLOW.equals(context.documentType())
                || WorkflowCatalog.syncing() || RETIRING.get()) return;
        Workflow old = context.oldDocument() instanceof Workflow before ? before : null;
        String status = row.getStatus() == null || row.getStatus().isBlank() ? Workflow.DRAFT : row.getStatus();
        row.setStatus(status);

        if (old == null) {
            row.setApp(null);
            if (!Workflow.DRAFT.equals(status) && !Workflow.PUBLISHED.equals(status))
                throw new BaobabValidationException("A new workflow starts as Draft or Published.");
        } else {
            String was = old.getStatus();
            if (Workflow.RETIRED.equals(was)) throw new BaobabValidationException("A retired version cannot change.");
            if (Workflow.RETIRED.equals(status)) throw new BaobabValidationException("Versions retire on their own when a newer one is published.");
            if (!Workflow.DRAFT.equals(was)) {
                if (!Objects.equals(old.getDefinition(), row.getDefinition()) || !Objects.equals(old.getWorkflowName(), row.getWorkflowName())
                        || !Objects.equals(old.getDocumentType(), row.getDocumentType()) || tablesChange(old, row))
                    throw new BaobabValidationException("A published workflow cannot change. Duplicate it, change the copy and publish it.");
                if (Workflow.DRAFT.equals(status)) throw new BaobabValidationException("A published workflow cannot go back to Draft.");
            } else if (old.getApp() != null && !old.getApp().isBlank()) {
                throw new BaobabValidationException("A workflow an app ships can only be published or disabled.");
            }
            row.setApp(old.getApp());
        }

        if (old == null || Workflow.DRAFT.equals(old.getStatus())) edit(row);
        WorkflowDefinition definition = Workflow.DRAFT.equals(status) ? lenient(row) : checked(row);
        requireAllowed(row.getDocumentType());
        if (Workflow.PUBLISHED.equals(status) && (old == null || !Workflow.PUBLISHED.equals(old.getStatus()))) {
            otherPublished(row).ifPresent(other -> {
                throw new BaobabConflictException("\"" + other.getWorkflowName() + "\" is the published workflow for " + row.getDocumentType()
                        + ". Disable it first; a document has one published workflow at a time.");
            });
            if (old == null || Workflow.DRAFT.equals(old.getStatus())) row.setWorkflowVersion(nextVersion(row.getWorkflowName()));
        }
        if (row.getWorkflowVersion() == null) row.setWorkflowVersion(0);
        if (definition != null) row.setChecksum(WorkflowCatalog.checksum(row.getDefinition()));
    }

    private void afterSave(Document document, HookContext context) {
        if (!(document instanceof Workflow row) || !BaobabConstants.Resources.WORKFLOW.equals(context.documentType()) || WorkflowCatalog.syncing()) return;
        if (Workflow.PUBLISHED.equals(row.getStatus())) {
            // A newer version of the same workflow replaces the one before it; records running on that one keep it.
            // Retired versions stop matching, so the first page is read again until none are left.
            List<Workflow> older;
            do {
                older = workflows.getList(BaobabConstants.Resources.WORKFLOW, List.of(
                        new FilterCriterion(Workflow.WORKFLOW_NAME, SqlFilterOperator.EQ, row.getWorkflowName()),
                        new FilterCriterion(Workflow.STATUS, SqlFilterOperator.IN, List.of(Workflow.PUBLISHED, Workflow.DISABLED)),
                        new FilterCriterion("name", SqlFilterOperator.NE, row.getName())), 100, 0);
                for (Workflow version : older) {
                    version.setStatus(Workflow.RETIRED);
                    TenantContext.runAs(TenantContext.system(TenantContext.requireTenantId()), () -> retire(version));
                }
            } while (older.size() == 100);
            catalog.requireFields(row.getDocumentType(), catalog.parse(row.getDefinition()).stateField());
        }
        catalog.changed(TenantContext.requireTenantId());
        caches.workspace(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME).clear();
    }

    private void retire(Workflow older) {
        RETIRING.set(true);
        try {
            workflows.save(older);
        } finally {
            RETIRING.set(false);
        }
    }

    private static final ThreadLocal<Boolean> RETIRING = ThreadLocal.withInitial(() -> false);

    private void beforeDelete(Document document, HookContext context) {
        if (!(document instanceof Workflow row) || !BaobabConstants.Resources.WORKFLOW.equals(context.documentType())) return;
        if (!Workflow.DRAFT.equals(row.getStatus()))
            throw new BaobabValidationException("Only a draft workflow can be deleted. Disable it instead, so people can go back to it.");
        requireAllowed(row.getDocumentType());
    }

    /** One move as the builder draws it: what pressing it means, worked out by the engine's own rule. */
    record Line(String from, String action, String to, String decision, List<List<Object>> when, boolean reason, @Nullable String by) {}

    /**
     * What the tables compile to, without saving: the definition, its moves with their meaning, problems that block
     * saving a valid workflow or publishing it, warnings that are allowed but probably mistakes, and the workflow in
     * plain words, step by step.
     */
    record Compiled(@Nullable JsonNode definition, List<Line> lines, List<String> problems,
                    List<WorkflowWords.Warning> warnings, List<WorkflowWords.Step> words) {}

    /**
     * Compiles the guided tables as a save would, without saving, for the visual builder; given a definition and no
     * rows, only reads it (a shipped, published or JSON workflow, drawn read-only): the caller must be allowed
     * to set workflows up for the document. Problems come back as a list instead of an error.
     */
    Compiled compile(String name, String document, String description, Object steps, Object approvers, Object moves, @Nullable JsonNode given) {
        boolean drawOnly = given != null && given.isObject() && !WorkflowEditor.hasRows(steps, approvers, moves);
        String documentType = drawOnly ? given.path("document").asString(document) : document;
        requireAllowed(documentType);
        JsonNode definition;
        try {
            definition = drawOnly ? given : editor.compile(name, document, description, steps, approvers, moves, null, this::personEmail);
        } catch (BaobabValidationException invalid) {
            return new Compiled(null, List.of(), List.of(WorkflowWords.plain(invalid.getMessage())), List.of(), List.of());
        }
        List<String> problems = WorkflowWords.plain(catalog.validate(definition));
        List<WorkflowWords.Warning> warnings = new java.util.ArrayList<>(WorkflowWords.warnings(definition));
        warnings.addAll(documentWarnings(documentType));
        return new Compiled(definition, problems.isEmpty() ? lines(catalog.parse(definition.toString())) : roughLines(definition), problems,
                warnings, WorkflowWords.steps(definition));
    }

    /**
     * Setup gaps in the document itself that make a workflow hard to use, though they do not stop publishing: records
     * named only by their id in My approvals, and no role yet allowed to create records, so nobody can start it.
     */
    private List<WorkflowWords.Warning> documentWarnings(String documentType) {
        if (documentType == null || documentType.isBlank()) return List.of();
        com.baobab.core.metadata.BResourceDefinition definition = registry.find(documentType).orElse(null);
        if (definition == null) return List.of();
        List<WorkflowWords.Warning> warnings = new java.util.ArrayList<>();
        if (!com.baobab.server.api.RecordTitle.hasTitleField(definition))
            warnings.add(new WorkflowWords.Warning(null, documentType + " has no field named Title, Name, Subject, Label or Description, "
                    + "so My approvals and lists call its records by their id. Add one in the form builder, or name records by a field."));
        List<com.baobab.core.document.BaobabDocument> creating = com.baobab.core.persistence.BaobabPages.all(
                        (filters, order, size) -> documents.getList(BaobabConstants.Resources.ROLE_PERMISSION, filters, order, size, 0),
                        List.of(new FilterCriterion("document_type", SqlFilterOperator.EQ, documentType))).stream()
                .filter(permission -> truthy(permission.fieldValue("has_create"))).toList();
        List<String> creators = creating.stream().map(permission -> roleName(String.valueOf(permission.fieldValue("role"))))
                .distinct().sorted().toList();
        // Only the roles that design the document may create it: usually the developer's own grant, not the business's.
        boolean designersOnly = !creating.isEmpty() && creating.stream().allMatch(permission -> truthy(permission.fieldValue("can_design")));
        if (creators.isEmpty())
            warnings.add(new WorkflowWords.Warning(null, "No role may create " + documentType + " records yet, so nobody can start this "
                    + "workflow. Give a role Create on " + documentType + " under Permissions."));
        else if (designersOnly)
            warnings.add(new WorkflowWords.Warning(null, "Only people with " + String.join(", ", creators) + " may create " + documentType
                    + " records, so only they can start this workflow. Give the people who start requests Create on it under Permissions."));
        return warnings;
    }

    /** A Role Permission's role link holds the role's id; people know it by its name. */
    private String roleName(String id) {
        return documents.getDocument(BaobabConstants.Resources.ROLE, id).map(role -> role.fieldValue("role_name"))
                .map(String::valueOf).orElse(id);
    }

    private static boolean truthy(Object value) {
        return value instanceof Boolean flag ? flag : value instanceof Number number ? number.intValue() != 0
                : value != null && List.of("1", "true").contains(value.toString().toLowerCase(java.util.Locale.ROOT));
    }

    private static List<Line> lines(WorkflowDefinition parsed) {
        List<Line> lines = new java.util.ArrayList<>();
        for (WorkflowDefinition.Transition move : parsed.transitions())
            for (String from : move.from())
                lines.add(new Line(from, move.action(), move.to(), parsed.decision(move, from).name().toLowerCase(java.util.Locale.ROOT),
                        move.when(), move.reason(), move.by()));
        return lines;
    }

    /**
     * Moves of a definition that does not pass yet, so the builder can still draw it while someone works on it: a move
     * into a rejected final rejects, into corrections or a draft returns, anything else goes forward.
     */
    @SuppressWarnings("unchecked")
    private List<Line> roughLines(JsonNode definition) {
        java.util.Map<String, String> kinds = new java.util.HashMap<>();
        java.util.Set<String> rejected = new java.util.HashSet<>();
        for (JsonNode state : definition.path("states")) {
            String name = state.path("name").asString("");
            kinds.put(name, state.path("kind").asString(""));
            if ("rejected".equals(WorkflowDefinition.outcomeOf(state.path("outcome").asString(null)))) rejected.add(name);
        }
        List<Line> lines = new java.util.ArrayList<>();
        for (JsonNode move : definition.path("transitions")) {
            String to = move.path("to").asString("");
            List<String> from = move.path("from").isArray() ? mapper.convertValue(move.path("from"), List.class) : List.of(move.path("from").asString(""));
            List<List<Object>> when = move.path("when").isArray() ? mapper.convertValue(move.path("when"), List.class) : List.of();
            for (String source : from) {
                String kind = kinds.getOrDefault(to, "");
                String decision = "final".equals(kind) && rejected.contains(to) ? "reject"
                        : ("corrections".equals(kind) || "draft".equals(kind)) && !"draft".equals(kinds.get(source)) ? "return"
                        : "draft".equals(kinds.get(source)) || "corrections".equals(kinds.get(source)) ? "move" : "approve";
                lines.add(new Line(source, move.path("action").asString(""), to, decision, when, move.path("reason").asBoolean(false),
                        move.path("by").asString(null)));
            }
        }
        return lines;
    }

    private void requireAllowed(String documentType) {
        if (RETIRING.get()) return;
        if (documentType == null || registry.find(documentType).isEmpty())
            throw new BaobabValidationException("Document \"" + documentType + "\" does not exist.");
        if (!allows(documentType)) throw new BaobabValidationException(documentType + " does not allow workflows.");
        if (!security.hasDocumentPermission(documentType, ACTION))
            throw new BaobabPermissionDeniedException("You may not set up workflows for " + documentType + ". Ask for the \"" + ACTION
                    + "\" action on it.");
    }

    /**
     * Guided mode writes the definition from the tables; switching a JSON workflow to Guided fills the tables when
     * they can show it. A new record with a definition and no rows, such as one sent over REST, keeps JSON.
     */
    /**
     * Whether a save would change what a published workflow's guided tables say: they are compiled as a draft's would
     * be and compared with the published definition, so a changed due time or approver is refused while the same rows
     * read back in another form are not.
     */
    /** The guided tables for a definition, ready for the form's pickers, or what they cannot show. */
    record GuidedTables(List<java.util.Map<String, Object>> steps, List<java.util.Map<String, Object>> approvers,
            List<java.util.Map<String, Object>> moves, List<String> unsupported) {}

    /** Fills the guided tables when someone switches a JSON workflow to Guided, before anything is saved. */
    @SuppressWarnings("unchecked")
    GuidedTables tables(JsonNode definition) {
        if (definition == null || !definition.isObject() || definition.path("states").isEmpty())
            return new GuidedTables(List.of(), List.of(), List.of(), List.of());
        WorkflowEditor.Tables tables = editor.decompile(definition, this::personId);
        List<java.util.Map<String, Object>> steps = mapper.convertValue(tables.steps(), List.class);
        List<java.util.Map<String, Object>> approvers = mapper.convertValue(tables.approvers(), List.class);
        List<java.util.Map<String, Object>> moves = mapper.convertValue(tables.moves(), List.class);
        choices(approvers, "who", "person", "who");
        choices(steps, "escalate_to", "escalate_person", "escalate");
        return new GuidedTables(steps, approvers, moves, tables.unsupported());
    }

    private boolean tablesChange(Workflow old, Workflow row) {
        if (!Workflow.GUIDED.equals(old.getEditor()) || !WorkflowEditor.hasRows(row.getSteps(), row.getApprovers(), row.getMoves())) return false;
        try {
            JsonNode compiled = editor.compile(old.getWorkflowName(), old.getDocumentType(), old.getDescription(), row.getSteps(),
                    row.getApprovers(), row.getMoves(), null, this::personEmail);
            // Tables against tables, both read the same way today: a version saved by an older editor may compile to
            // slightly different JSON, and only changing its status must not count as changing it.
            if (WorkflowEditor.hasRows(old.getSteps(), old.getApprovers(), old.getMoves())) {
                JsonNode before = editor.compile(old.getWorkflowName(), old.getDocumentType(), old.getDescription(), old.getSteps(),
                        old.getApprovers(), old.getMoves(), null, this::personEmail);
                return !compiled.equals(before);
            }
            return !compiled.equals(json(old));
        } catch (RuntimeException unreadable) {
            return true;
        }
    }

    private void edit(Workflow row) {
        boolean rows = WorkflowEditor.hasRows(row.getSteps(), row.getApprovers(), row.getMoves());
        boolean hasJson = row.getDefinition() != null && !row.getDefinition().isBlank();
        String mode = row.getEditor() == null || row.getEditor().isBlank() ? (rows || !hasJson ? Workflow.GUIDED : Workflow.JSON) : row.getEditor();
        row.setEditor(mode);
        if (Workflow.JSON.equals(mode)) {
            row.setSteps(null);
            row.setApprovers(null);
            row.setMoves(null);
            // Pasted on one line, the definition is saved indented so people can read it; invalid JSON is kept as typed for the checks to name.
            if (hasJson) {
                try {
                    row.setDefinition(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(mapper.readTree(row.getDefinition())));
                } catch (RuntimeException notJson) {
                    // left as typed
                }
            }
        } else {
            plainTimes(row.getSteps());
            JsonNode base = hasJson ? json(row) : null;
            // JSON mode keeps no rows, so Guided with JSON and no rows means switching over: fill the tables from it.
            if (base != null && !rows && !base.path("states").isEmpty()) {
                WorkflowEditor.Tables tables = editor.decompile(base, this::personId);
                if (!tables.unsupported().isEmpty())
                    throw new BaobabValidationException("The guided tables cannot show this workflow: " + String.join("; ", tables.unsupported())
                            + ". Keep the JSON editor.");
                row.setSteps(childRows(tables.steps(), "WorkflowEditorStep"));
                row.setApprovers(childRows(tables.approvers(), "WorkflowEditorApprover"));
                row.setMoves(childRows(tables.moves(), "WorkflowEditorMove"));
                if (row.getWorkflowName() == null || row.getWorkflowName().isBlank()) row.setWorkflowName(base.path("workflow").asString(""));
                if (row.getDocumentType() == null || row.getDocumentType().isBlank()) row.setDocumentType(base.path("document").asString(""));
            }
            choices(row.getApprovers(), "who", "person", "who");
            choices(row.getSteps(), "escalate_to", "escalate_person", "escalate");
            row.setDefinition(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(editor.compile(row.getWorkflowName(),
                    row.getDocumentType(), row.getDescription(), row.getSteps(), row.getApprovers(), row.getMoves(), base, this::personEmail)));
        }
        row.setRoute(hasDefinition(row) ? WorkflowEditor.describe(json(row)) : null);
    }

    /** Steps rows keep times as the dropdowns offer them ("3 days"), even when sent as 3d over REST or by older drafts. */
    @SuppressWarnings("unchecked")
    private static void plainTimes(Object steps) {
        if (!(steps instanceof List<?> list)) return;
        for (Object item : list) {
            java.util.Map<String, Object> data = item instanceof com.baobab.core.document.BaobabDocument document ? document.getData()
                    : item instanceof java.util.Map<?, ?> map ? (java.util.Map<String, Object>) map : null;
            if (data == null) continue;
            for (String key : List.of("due", "remind_before"))
                if (data.get(key) instanceof String time && !time.isBlank())
                    data.put(key, WorkflowEditor.plainTime(WorkflowEditor.shortTime(time)));
        }
    }

    @SuppressWarnings("unchecked")
    private static void choices(Object rows, String whoKey, String personKey, String prefix) {
        if (!(rows instanceof List<?> list)) return;
        for (Object item : list) {
            java.util.Map<String, Object> data = item instanceof com.baobab.core.document.BaobabDocument document ? document.getData()
                    : item instanceof java.util.Map<?, ?> map ? (java.util.Map<String, Object>) map : null;
            if (data != null) WorkflowEditor.sortChoice(data, whoKey, personKey, prefix);
        }
    }

    @SuppressWarnings("unchecked")
    private List<GenericDocument> childRows(JsonNode rows, String type) {
        List<GenericDocument> documents = new java.util.ArrayList<>();
        for (JsonNode row : rows) {
            GenericDocument document = new GenericDocument();
            document.setResourceType(type);
            document.setData(mapper.convertValue(row, java.util.Map.class));
            documents.add(document);
        }
        return documents;
    }

    /** A Person cell holds the user's record id; the workflow names people by email. */
    private String personEmail(String id) {
        if (id.contains("@")) return id;
        // A User link holds the user's record id; older rows and the builder may hold their name.
        return user("id", id).or(() -> user("name", id)).map(user -> String.valueOf(user.fieldValue("email")))
                .orElseThrow(() -> new BaobabValidationException("Approvers: no user " + id + "."));
    }

    private String personId(String email) {
        return user("email", email.toLowerCase(java.util.Locale.ROOT)).map(com.baobab.core.document.BaobabDocument::getName).orElse(email);
    }

    private java.util.Optional<com.baobab.core.document.BaobabDocument> user(String field, String value) {
        return documents.getList(BaobabConstants.Resources.USER, List.of(new FilterCriterion(field, SqlFilterOperator.EQ, value)), 1, 0)
                .stream().findFirst();
    }

    private static boolean hasDefinition(Workflow row) {
        return row.getDefinition() != null && !row.getDefinition().isBlank();
    }

    /** A draft needs only its name and document, so it can be saved part done. */
    private WorkflowDefinition lenient(Workflow row) {
        JsonNode json = json(row);
        String name = json.path("workflow").asString("").trim();
        String document = json.path("document").asString("").trim();
        if (name.isEmpty() || document.isEmpty())
            throw new BaobabValidationException("A workflow needs a name and the document it applies to.");
        row.setWorkflowName(name);
        row.setDocumentType(document);
        return null;
    }

    private WorkflowDefinition checked(Workflow row) {
        JsonNode json = json(row);
        List<String> problems = catalog.validate(json);
        if (!problems.isEmpty())
            throw new BaobabValidationException("This workflow cannot be published: " + String.join("; ", WorkflowWords.plain(problems))
                    + (problems.stream().anyMatch(problem -> problem.startsWith("no app ")) ? ". Ask a developer to ship the missing rule." : "."));
        WorkflowDefinition definition = catalog.parse(row.getDefinition());
        row.setWorkflowName(definition.name());
        row.setDocumentType(definition.document());
        return definition;
    }

    private JsonNode json(Workflow row) {
        try {
            JsonNode json = mapper.readTree(row.getDefinition() == null ? "" : row.getDefinition());
            if (json == null || !json.isObject()) throw new BaobabValidationException("The definition must be a JSON object.");
            return json;
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new BaobabValidationException("The definition is not valid JSON: " + invalid.getOriginalMessage());
        }
    }

    /**
     * Publishes, disables or enables a saved workflow for the signed-in person, through the same checks as saving the
     * form. With {@code replace}, the workflow published for the same document is disabled first, in the same
     * transaction, so publishing never leaves the document with none or two. Answers the workflow it disabled, if any.
     */
    @org.springframework.transaction.annotation.Transactional
    @Nullable String changeStatus(String name, String status, boolean replace) {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.WORKFLOW, "write"))
            throw new com.baobab.core.exception.BaobabPermissionDeniedException("You may not change workflows.");
        if (!List.of(Workflow.PUBLISHED, Workflow.DISABLED).contains(status))
            throw new BaobabValidationException("A workflow can be published or disabled here.");
        Workflow row = workflows.getDocument(BaobabConstants.Resources.WORKFLOW, name)
                .orElseThrow(() -> new BaobabValidationException("No workflow " + name + "."));
        requireAllowed(row.getDocumentType());
        String disabled = null;
        if (replace && Workflow.PUBLISHED.equals(status)) {
            java.util.Optional<Workflow> other = otherPublished(row);
            if (other.isPresent()) {
                other.get().setStatus(Workflow.DISABLED);
                workflows.save(other.get());
                disabled = other.get().getWorkflowName();
            }
        }
        row.setStatus(status);
        workflows.save(row);
        return disabled;
    }

    private java.util.Optional<Workflow> otherPublished(Workflow row) {
        return workflows.getList(BaobabConstants.Resources.WORKFLOW, List.of(
                new FilterCriterion(Workflow.DOCUMENT_TYPE, SqlFilterOperator.EQ, row.getDocumentType()),
                new FilterCriterion(Workflow.STATUS, SqlFilterOperator.EQ, Workflow.PUBLISHED),
                new FilterCriterion(Workflow.WORKFLOW_NAME, SqlFilterOperator.NE, row.getWorkflowName())), 1, 0).stream().findFirst();
    }

    private int nextVersion(String workflowName) {
        List<Workflow> latest = workflows.getList(BaobabConstants.Resources.WORKFLOW,
                List.of(new FilterCriterion(Workflow.WORKFLOW_NAME, SqlFilterOperator.EQ, workflowName)),
                ListOrder.descending("workflow_version"), 1, 0);
        return latest.isEmpty() || latest.getFirst().getWorkflowVersion() == null ? 1 : latest.getFirst().getWorkflowVersion() + 1;
    }
}
