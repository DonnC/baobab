package com.baobab.server.workflow;

import com.baobab.core.document.Workflow;
import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.WorkflowService;
import com.baobab.core.workflow.Gate;
import com.baobab.core.workflow.WorkflowApprovers;
import com.baobab.core.workflow.WorkflowCheck;
import com.baobab.core.workflow.WorkflowCondition;
import com.baobab.core.workflow.WorkflowDefinition;
import com.baobab.core.workflow.WorkflowDefinitionParser;
import com.baobab.core.workflow.WorkflowScope;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Publishes the workflow files apps ship ({@code baobab/workflows/*.workflow.json}) and hands out the published
 * versions. A file is checked in full when the server starts, and a server with an invalid one does not start: a
 * document meant to be approved must never run without its approvals. A changed file publishes the next version;
 * records already in a workflow keep the version they started with.
 */
@Component
@Order(240)
@Slf4j
public class WorkflowCatalog implements ApplicationRunner {
    private static final String PATTERN = "classpath*:/baobab/workflows/*.workflow.json";

    /** A published version: the Workflow record that holds it, and the parsed definition. */
    public record Published(String record, int version, WorkflowDefinition definition) {}

    private record Loaded(String app, String file, String checksum, String json, WorkflowDefinition definition) {}

    private final WorkspaceAppResourceLoader appResources;
    private final BaobabSecurityBootstrapper tenants;
    private final BResourceRegistry registry;
    private final WorkflowService workflows;
    private final ObjectMapper mapper;
    private final Map<String, WorkflowCondition> conditions;
    private final Map<String, WorkflowApprovers> approvers;
    private final Map<String, WorkflowScope> scopes;
    private final Map<String, WorkflowCheck> checks;

    private volatile Map<String, Loaded> byDocument = Map.of();
    private final Map<String, Map<String, Published>> publishedByTenant = new ConcurrentHashMap<>();
    private final Map<String, WorkflowDefinition> byRecord = new ConcurrentHashMap<>();

    public WorkflowCatalog(WorkspaceAppResourceLoader appResources, BaobabSecurityBootstrapper tenants, BResourceRegistry registry,
            WorkflowService workflows, ObjectMapper mapper, List<WorkflowCondition> conditions, List<WorkflowApprovers> approvers,
            List<WorkflowScope> scopes, List<WorkflowCheck> checks) {
        this.appResources = appResources;
        this.tenants = tenants;
        this.registry = registry;
        this.workflows = workflows;
        this.mapper = mapper;
        this.conditions = byName(conditions, WorkflowCondition::name);
        this.approvers = byName(approvers, WorkflowApprovers::name);
        this.scopes = byName(scopes, WorkflowScope::name);
        this.checks = byName(checks, WorkflowCheck::name);
    }

    @Override
    public void run(ApplicationArguments args) {
        Map<String, Loaded> loaded = new LinkedHashMap<>();
        for (WorkspaceAppResourceLoader.AppRoleFile file : files()) {
            WorkflowDefinition definition = parseChecked(file.role(), file.appId() + "/" + file.fileName());
            Loaded other = loaded.get(definition.document());
            if (other != null && !other.definition().name().equals(definition.name()))
                throw new IllegalStateException("Document " + definition.document() + " has two workflows, " + other.definition().name()
                        + " and " + definition.name() + ". A document has one workflow.");
            String json = mapper.writeValueAsString(file.role());
            loaded.put(definition.document(), new Loaded(file.appId(), file.fileName(), sha256(json), json, definition));
        }
        byDocument = Map.copyOf(loaded);
        publishedByTenant.clear();
        for (String tenant : tenants.seededTenants()) published(tenant);
        if (!loaded.isEmpty()) log.info("Workflows: {}", loaded.values().stream().map(l -> l.definition().name() + " (" + l.definition().document() + ")").toList());
    }

    /** The published workflow of a document type, in the current workspace. */
    public Optional<Published> forDocument(String documentType) {
        if (!byDocument.containsKey(documentType)) return Optional.empty();
        return Optional.ofNullable(published(TenantContext.requireTenantId()).get(documentType));
    }

    /** The workflow file of a document type exactly as its app ships it, for REST and the assistant. */
    public Optional<String> source(String documentType) {
        return Optional.ofNullable(byDocument.get(documentType)).map(Loaded::json);
    }

    /** The field holding the state of a document's workflow, or empty when it has none. */
    public Optional<String> stateField(String documentType) {
        return Optional.ofNullable(byDocument.get(documentType)).map(loaded -> loaded.definition().stateField());
    }

    /** Whether a document type has a workflow at all; cheap, for hooks that run on every save. */
    public boolean governs(String documentType) {
        return byDocument.containsKey(documentType);
    }

    /** A published version by its Workflow record, for records still running on it. */
    public WorkflowDefinition version(String record) {
        return byRecord.computeIfAbsent(record, key -> {
            Workflow row = workflows.getDocument(com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW, key)
                    .orElseThrow(() -> new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, "Workflow version " + key + " is missing."));
            return WorkflowDefinitionParser.parse(mapper.readTree(row.getDefinition()));
        });
    }

    /** Problems the file has, checked like the server does when it starts; empty when it would publish. */
    public List<String> validate(JsonNode file) {
        try {
            WorkflowDefinition definition = WorkflowDefinitionParser.parse(file);
            return serverProblems(definition);
        } catch (BaobabWorkflowException invalid) {
            return invalid.getProblems().isEmpty() ? List.of(invalid.getMessage()) : invalid.getProblems();
        }
    }

    public Optional<WorkflowCondition> condition(String name) { return Optional.ofNullable(conditions.get(name)); }
    public Optional<WorkflowApprovers> approvers(String name) { return Optional.ofNullable(approvers.get(name)); }
    public Optional<WorkflowScope> scope(String name) { return Optional.ofNullable(scopes.get(name)); }
    public Optional<WorkflowCheck> check(String name) { return Optional.ofNullable(checks.get(name)); }

    private WorkflowDefinition parseChecked(JsonNode file, String where) {
        WorkflowDefinition definition;
        try {
            definition = WorkflowDefinitionParser.parse(file);
        } catch (BaobabWorkflowException invalid) {
            throw new IllegalStateException(where + ": " + invalid.getMessage(), invalid);
        }
        List<String> problems = serverProblems(definition);
        if (!problems.isEmpty()) throw new IllegalStateException(where + ": workflow " + definition.name() + " is not valid: " + String.join("; ", problems));
        return definition;
    }

    /** What only the server can check: the document, its fields and the named app rules. */
    private List<String> serverProblems(WorkflowDefinition definition) {
        List<String> problems = new ArrayList<>();
        Optional<BResourceDefinition> document = registry.find(definition.document());
        if (document.isEmpty()) return List.of("document \"" + definition.document() + "\" does not exist");
        Map<String, BFieldDefinition> fields = document.get().fieldMap();
        java.util.function.Consumer<String> field = name -> {
            if (!fields.containsKey(name)) problems.add("document " + definition.document() + " has no field \"" + name + "\"");
        };
        definition.appliesWhen().forEach(condition -> field.accept(String.valueOf(condition.getFirst())));
        definition.materialFields().forEach(field);
        for (WorkflowDefinition.State state : definition.states()) {
            state.editable().forEach(field);
            if (state.approvers() != null) for (Gate.Leaf leaf : state.approvers().leaves()) {
                if (leaf.pool() == Gate.Pool.FIELD) field.accept(leaf.value());
                if (leaf.pool() == Gate.Pool.RULE && !approvers.containsKey(leaf.value()))
                    problems.add("no app rule named \"" + leaf.value() + "\" gives approvers (a WorkflowApprovers bean)");
                if (leaf.scope() != null && !scopes.containsKey(leaf.scope()))
                    problems.add("no app scope named \"" + leaf.scope() + "\" (a WorkflowScope bean)");
            }
        }
        for (WorkflowDefinition.Transition move : definition.transitions()) {
            move.when().forEach(condition -> field.accept(String.valueOf(condition.getFirst())));
            if (move.whenRule() != null && !conditions.containsKey(move.whenRule()))
                problems.add("no app condition named \"" + move.whenRule() + "\" (a WorkflowCondition bean)");
            if (move.check() != null && !checks.containsKey(move.check()))
                problems.add("no app check named \"" + move.check() + "\" (a WorkflowCheck bean)");
        }
        return problems.stream().distinct().toList();
    }

    /** The versions in force in a workspace, publishing a changed file as the next version the first time it is asked. */
    private Map<String, Published> published(String tenant) {
        return publishedByTenant.computeIfAbsent(tenant, key -> TenantContext.callAs(TenantContext.system(key), () -> {
            Map<String, Published> result = new LinkedHashMap<>();
            for (Loaded file : byDocument.values()) result.put(file.definition().document(), publish(file));
            return Map.copyOf(result);
        }));
    }

    private Published publish(Loaded file) {
        List<Workflow> rows = workflows.getList(com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW,
                List.of(new FilterCriterion(Workflow.WORKFLOW_NAME, SqlFilterOperator.EQ, file.definition().name())),
                ListOrder.descending("workflow_version"), 1, 0);
        Workflow latest = rows.isEmpty() ? null : rows.getFirst();
        if (latest != null && file.checksum().equals(latest.getChecksum())) {
            byRecord.putIfAbsent(latest.getName(), file.definition());
            return new Published(latest.getName(), latest.getWorkflowVersion(), file.definition());
        }
        if (latest != null && Workflow.PUBLISHED.equals(latest.getStatus())) {
            latest.setStatus(Workflow.RETIRED);
            workflows.save(latest);
        }
        Workflow row = new Workflow();
        row.setResourceType(com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW);
        row.setWorkflowName(file.definition().name());
        row.setDocumentType(file.definition().document());
        row.setApp(file.app());
        row.setWorkflowVersion(latest == null ? 1 : latest.getWorkflowVersion() + 1);
        row.setStatus(Workflow.PUBLISHED);
        row.setChecksum(file.checksum());
        row.setDescription(file.definition().description());
        row.setDefinition(file.json());
        Workflow saved = workflows.insert(com.baobab.core.utils.BaobabConstants.Resources.WORKFLOW, row);
        byRecord.put(saved.getName(), file.definition());
        log.info("Published workflow {} version {} from {}/{}", saved.getWorkflowName(), saved.getWorkflowVersion(), file.app(), file.file());
        return new Published(saved.getName(), saved.getWorkflowVersion(), file.definition());
    }

    /** Workflow files on the classpath (apps built into the server), then installed app folders; the folder wins. */
    List<WorkspaceAppResourceLoader.AppRoleFile> files() {
        Map<String, WorkspaceAppResourceLoader.AppRoleFile> byName = new LinkedHashMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(PATTERN)) {
                String fileName = resource.getFilename() == null ? "" : resource.getFilename();
                byName.put(fileName, new WorkspaceAppResourceLoader.AppRoleFile("classpath", fileName, mapper.readTree(resource.getInputStream())));
            }
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("Failed to read workflow files", exception);
        }
        for (WorkspaceAppResourceLoader.AppRoleFile file : appResources.loadInstalledAppWorkflows()) byName.put(file.fileName(), file);
        return new ArrayList<>(byName.values());
    }

    private static <T> Map<String, T> byName(List<T> beans, Function<T, String> name) {
        return beans.stream().collect(Collectors.toUnmodifiableMap(name, bean -> bean, (a, b) -> {
            throw new IllegalStateException("Two workflow extensions are named \"" + name.apply(a) + "\"");
        }));
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    Set<String> documents() {
        return byDocument.keySet();
    }
}
