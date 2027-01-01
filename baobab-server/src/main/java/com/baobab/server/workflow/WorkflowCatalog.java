package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Workflow;
import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.WorkflowService;
import com.baobab.core.siteevent.BaobabOnSiteEvent;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.SiteEvent;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.CommittedEffects;
import com.baobab.core.workflow.Gate;
import com.baobab.core.workflow.WorkflowApprovers;
import com.baobab.core.workflow.WorkflowCheck;
import com.baobab.core.workflow.WorkflowCondition;
import com.baobab.core.workflow.WorkflowDefinition;
import com.baobab.core.workflow.WorkflowDefinitionParser;
import com.baobab.core.workflow.WorkflowScope;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import java.io.IOException;
import java.util.HashSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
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
 * The workflows in force in each workspace. Apps ship files ({@code baobab/workflows/*.workflow.json}); a file is checked
 * in full when the server starts, and a server with an invalid one does not start. People with the {@code workflow}
 * action on a document can also make workflows in Desk as Workflow records. One workflow is published per document in
 * a workspace; the others are Disabled. A changed file publishes the next version unless the workspace turned that
 * workflow off or uses another one; records already in a workflow keep the version they started with.
 *
 * <p>Each workspace's workflows are read once and kept in memory until a Workflow record changes. With several
 * servers, a change takes effect on the others when they restart or read the workspace again.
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

    /** A workspace's workflows: the published one per document, and every document with a published or disabled one. */
    private record InForce(Map<String, Published> active, Set<String> involved, long readAt) {}

    /** Sent to every server when a workspace's workflows change, so each reads them again. */
    public static final String TOPIC = "baobab.workflows-changed";
    /** How long a server keeps a workspace's workflows if it misses that message. */
    static final long KEEP_MILLIS = 300_000;


    private static long version(Workflow row) {
        return row.getWorkflowVersion() == null ? 0 : row.getWorkflowVersion().longValue();
    }
    private static final ThreadLocal<Boolean> SYNCING = ThreadLocal.withInitial(() -> false);

    private volatile Map<String, Loaded> byDocument = Map.of();
    private final Map<String, InForce> publishedByTenant = new ConcurrentHashMap<>();
    private final Set<String> fielded = ConcurrentHashMap.newKeySet();
    private final Map<String, WorkflowDefinition> byRecord = new ConcurrentHashMap<>();
    /** Workspaces whose shipped workflow files were recorded since this server started; files change only with a release. */
    private final Set<String> synced = ConcurrentHashMap.newKeySet();
    private BaobabSiteEvents siteEvents;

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
        synced.clear();
        for (String tenant : tenants.seededTenants()) published(tenant);
        if (!loaded.isEmpty()) log.info("Workflows: {}", loaded.values().stream().map(l -> l.definition().name() + " (" + l.definition().document() + ")").toList());
    }

    /** The published workflow of a document type, in the current workspace. */
    public Optional<Published> forDocument(String documentType) {
        return inForce().map(now -> now.active().get(documentType));
    }

    /** The published workflow of a document type as JSON, in the file format, for REST and the assistant. */
    public Optional<String> source(String documentType) {
        return forDocument(documentType).flatMap(published -> workflows.getDocument(BaobabConstants.Resources.WORKFLOW,
                published.record())).map(Workflow::getDefinition);
    }

    /** The field holding the state of a document's workflow, or empty when it has none in this workspace. */
    public Optional<String> stateField(String documentType) {
        Optional<String> active = forDocument(documentType).map(published -> published.definition().stateField());
        if (active.isPresent() || !involves(documentType)) return active;
        return Optional.ofNullable(byDocument.get(documentType)).map(loaded -> loaded.definition().stateField())
                .or(() -> Optional.of(WorkflowDefinition.DEFAULT_STATE_FIELD));
    }

    /** Whether new records of a document type start a workflow in this workspace; cheap, for hooks on every save. */
    public boolean governs(String documentType) {
        return forDocument(documentType).isPresent();
    }

    /**
     * Whether a document type has a published or disabled workflow in this workspace: its records may be part way
     * through one, so they stay locked and show their state even while no workflow starts new ones.
     */
    public boolean involves(String documentType) {
        return inForce().map(now -> now.involved().contains(documentType)).orElse(false);
    }

    /** Reads the workspace's workflows again on next use, on this server. */
    public void forget(String tenant) {
        if (!SYNCING.get() && tenant != null) publishedByTenant.remove(tenant);
    }

    /**
     * A Workflow record changed: this server reads the workspace's workflows again now and once the change commits,
     * and every other server is told to as well. A server that misses the message reads them within {@link #KEEP_MILLIS}.
     */
    public void changed(String tenant) {
        if (SYNCING.get()) return;
        forget(tenant);
        CommittedEffects.run(() -> forget(tenant));
        if (siteEvents != null && siteEvents.sharedBetweenServers()) siteEvents.publishAfterCommit(TOPIC, Map.of());
    }

    @Autowired(required = false)
    void siteEvents(BaobabSiteEvents siteEvents) {
        this.siteEvents = siteEvents;
    }

    @BaobabOnSiteEvent(TOPIC)
    void changedElsewhere(SiteEvent event) {
        if (!event.fromHere()) forget(event.workspace());
    }

    /** True while the catalog writes Workflow records itself, so their guard lets it. */
    static boolean syncing() {
        return SYNCING.get();
    }

    /** Gives a document its state field and tracking, once, the first time any workspace uses a workflow on it. */
    void requireFields(String documentType, String stateField) {
        if (fielded.add(documentType + "|" + stateField)) {
            BFieldDefinition field = WorkflowFields.stateField(stateField);
            registry.require(documentType, definition -> definition.withTracking().withField(field));
        }
    }

    /** Parses a stored definition, checked as for publishing; problems name what to fix. */
    public WorkflowDefinition parse(String json) {
        return WorkflowDefinitionParser.parse(mapper.readTree(json));
    }

    private Optional<InForce> inForce() {
        if (SYNCING.get()) return Optional.empty();
        return TenantContext.current().map(TenantExecution::tenantId).map(this::published);
    }

    /** A published version by its Workflow record, for records still running on it. */
    public WorkflowDefinition version(String record) {
        return byRecord.computeIfAbsent(record, key -> {
            Workflow row = workflows.getDocument(BaobabConstants.Resources.WORKFLOW, key)
                    .orElseThrow(() -> new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, "Workflow version " + key + " is missing."));
            return WorkflowDefinitionParser.parsePublished(mapper.readTree(row.getDefinition()));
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
    /** The approver rule a workflow names, as {@code rule} or {@code rule:variant}. */
    public Optional<WorkflowApprovers> approvers(String name) {
        if (name == null) return Optional.empty();
        WorkflowApprovers exact = approvers.get(name);
        if (exact != null) return Optional.of(exact);
        int colon = name.indexOf(':');
        return colon > 0 ? Optional.ofNullable(approvers.get(name.substring(0, colon))) : Optional.empty();
    }

    /** The people a named approver rule gives for the record, passing on the variant after {@code :} when there is one. */
    public List<String> approverPeople(String name, BaobabDocument record) {
        WorkflowApprovers rule = approvers(name).orElseThrow();
        return approvers.containsKey(name) ? rule.approvers(record) : rule.approvers(record, name.substring(name.indexOf(':') + 1));
    }

    private static final int MAX_VARIANTS = 200;

    /** Each rule's variants for a document type, by full name; a rule that fails to list them offers none. */
    private Map<String, WorkflowApprovers.Variant> variants(String documentType) {
        Map<String, WorkflowApprovers.Variant> all = new TreeMap<>();
        for (WorkflowApprovers rule : approvers.values()) {
            try {
                rule.variants(documentType).stream().limit(MAX_VARIANTS)
                        .forEach(variant -> all.put(rule.name() + ":" + variant.value(), variant));
            } catch (RuntimeException failure) {
                log.warn("Approver rule {} could not list its choices: {}", rule.name(), failure.getMessage());
            }
        }
        return all;
    }
    public Optional<WorkflowScope> scope(String name) { return Optional.ofNullable(scopes.get(name)); }
    /** A scope as people read it ("People in the request's unit"), or its name when unknown. */
    public String scopeLabel(String name) { return scope(name).map(WorkflowScope::label).orElse(name); }
    public Optional<WorkflowCheck> check(String name) { return Optional.ofNullable(checks.get(name)); }

    /** The names of the app rules installed, by kind: what a workflow may name. */
    Map<String, List<String>> ruleNames(String documentType) {
        Set<String> approverNames = new TreeSet<>(approvers.keySet());
        approverNames.addAll(variants(documentType).keySet());
        return Map.of("approvers", sorted(approverNames), "conditions", sorted(conditions.keySet()),
                "checks", sorted(checks.keySet()), "scopes", sorted(scopes.keySet()));
    }

    /** The label and description of every installed app rule, by name, for the guided editor's lists. */
    Map<String, RuleHelp> ruleHelp(String documentType) {
        Map<String, RuleHelp> help = new TreeMap<>();
        approvers.values().forEach(rule -> help.put(rule.name(), new RuleHelp(rule.label(), rule.description())));
        variants(documentType).forEach((name, variant) -> help.put(name, new RuleHelp(variant.label(), variant.description())));
        conditions.values().forEach(rule -> help.put(rule.name(), new RuleHelp(rule.label(), rule.description())));
        checks.values().forEach(rule -> help.put(rule.name(), new RuleHelp(rule.label(), rule.description())));
        scopes.values().forEach(rule -> help.put(rule.name(), new RuleHelp(rule.label(), rule.description())));
        return help;
    }

    record RuleHelp(String label, String description) {}

    private static List<String> sorted(Set<String> names) {
        return names.stream().sorted().toList();
    }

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
        Consumer<String> field = name -> {
            if (!fields.containsKey(name)) problems.add("document " + definition.document() + " has no field \"" + name + "\"");
        };
        definition.appliesWhen().forEach(condition -> field.accept(String.valueOf(condition.getFirst())));
        definition.materialFields().forEach(field);
        for (WorkflowDefinition.State state : definition.states()) {
            state.editable().forEach(field);
            List<Gate.Leaf> leaves = new ArrayList<>(state.approvers() == null ? List.of() : state.approvers().leaves());
            if (state.overdue() != null) {
                leaves.addAll(state.overdue().tell());
                if (state.overdue().escalateTo() != null) leaves.add(state.overdue().escalateTo());
            }
            for (Gate.Leaf leaf : leaves) {
                if (leaf.pool() == Gate.Pool.FIELD || leaf.pool() == Gate.Pool.MANAGER && !"maker".equals(leaf.value())) field.accept(leaf.value());
                if (leaf.pool() == Gate.Pool.RULE && approvers(leaf.value()).isEmpty())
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
    private InForce published(String tenant) {
        InForce known = publishedByTenant.get(tenant);
        if (known != null && System.currentTimeMillis() - known.readAt() < KEEP_MILLIS) return known;
        InForce read = TenantContext.callAs(TenantContext.system(tenant), () -> {
            if (!synced.contains(tenant)) {
                SYNCING.set(true);
                try {
                    for (Loaded file : byDocument.values()) sync(file);
                } finally {
                    SYNCING.set(false);
                }
                synced.add(tenant);
            }
            Map<String, Published> active = new LinkedHashMap<>();
            Set<String> involved = new HashSet<>();
            // Every published or disabled version, a page at a time; for each type the highest published version wins.
            Map<String, Workflow> newest = new LinkedHashMap<>();
            BaobabPages.each((filters, order, size) -> workflows.getList(BaobabConstants.Resources.WORKFLOW, filters, order, size, 0),
                    List.of(new FilterCriterion(Workflow.STATUS, SqlFilterOperator.IN, List.of(Workflow.PUBLISHED, Workflow.DISABLED))), BaobabPages.defaultSize(), page -> {
                        for (Workflow row : page) {
                            involved.add(row.getDocumentType());
                            if (!Workflow.PUBLISHED.equals(row.getStatus())) continue;
                            Workflow best = newest.get(row.getDocumentType());
                            if (best == null || version(row) > version(best)) newest.put(row.getDocumentType(), row);
                        }
                    });
            for (Workflow row : newest.values()) {
                WorkflowDefinition definition = byRecord.computeIfAbsent(row.getName(), key -> WorkflowDefinitionParser.parsePublished(mapper.readTree(row.getDefinition())));
                active.put(row.getDocumentType(), new Published(row.getName(), row.getWorkflowVersion(), definition));
                requireFields(row.getDocumentType(), definition.stateField());
            }
            return new InForce(Map.copyOf(active), Set.copyOf(involved), System.currentTimeMillis());
        });
        if (known == null) {
            InForce raced = publishedByTenant.putIfAbsent(tenant, read);
            return raced == null ? read : raced;
        }
        publishedByTenant.put(tenant, read);
        return read;
    }

    /**
     * Records a shipped file as a Workflow version in the current workspace. An unchanged file keeps its row, whatever
     * its status. A changed one becomes the next version: published, unless the workspace turned that workflow off or
     * publishes another workflow for the document, in which case it is added as Disabled.
     */
    private void sync(Loaded file) {
        List<Workflow> rows = workflows.getList(BaobabConstants.Resources.WORKFLOW,
                List.of(new FilterCriterion(Workflow.WORKFLOW_NAME, SqlFilterOperator.EQ, file.definition().name())),
                ListOrder.descending("workflow_version"), 1, 0);
        Workflow newest = rows.isEmpty() ? null : rows.getFirst();
        // Only the file's own versions are compared with the file. A version made in Desk under the same name, such as
        // an edited duplicate, belongs to the workspace and is never retired or replaced by the shipped file.
        List<Workflow> shipped = workflows.getList(BaobabConstants.Resources.WORKFLOW,
                List.of(new FilterCriterion(Workflow.WORKFLOW_NAME, SqlFilterOperator.EQ, file.definition().name()),
                        new FilterCriterion(Workflow.APP, SqlFilterOperator.EQ, file.app())),
                ListOrder.descending("workflow_version"), 1, 0);
        Workflow latest = shipped.isEmpty() ? null : shipped.getFirst();
        boolean deskOwn = newest != null && (newest.getApp() == null || newest.getApp().isBlank());
        if (latest != null && file.checksum().equals(latest.getChecksum())) {
            byRecord.putIfAbsent(latest.getName(), file.definition());
            // The route in words follows the wording Baobab uses now; rewritten only when it differs.
            // So is the definition's layout: indented, to read in the form's code editor. The checksum stays the file's.
            String words = WorkflowEditor.describe(mapper.readTree(file.json()));
            String shown = pretty(file.json());
            if (!words.equals(latest.getRoute()) || !shown.equals(latest.getDefinition())) {
                if (latest.getRoute() == null || latest.getRoute().isBlank()) latest.setEditor(Workflow.JSON);
                latest.setRoute(words);
                latest.setDefinition(shown);
                workflows.save(latest);
            }
            return;
        }
        boolean off = deskOwn || latest != null && Workflow.DISABLED.equals(latest.getStatus())
                || !workflows.getList(BaobabConstants.Resources.WORKFLOW, List.of(
                        new FilterCriterion(Workflow.DOCUMENT_TYPE, SqlFilterOperator.EQ, file.definition().document()),
                        new FilterCriterion(Workflow.STATUS, SqlFilterOperator.EQ, Workflow.PUBLISHED),
                        new FilterCriterion(Workflow.WORKFLOW_NAME, SqlFilterOperator.NE, file.definition().name())), 1, 0).isEmpty();
        if (latest != null && Workflow.PUBLISHED.equals(latest.getStatus())) {
            latest.setStatus(Workflow.RETIRED);
            workflows.save(latest);
        }
        Workflow row = new Workflow();
        row.setResourceType(BaobabConstants.Resources.WORKFLOW);
        row.setWorkflowName(file.definition().name());
        row.setDocumentType(file.definition().document());
        row.setApp(file.app());
        row.setWorkflowVersion(newest == null ? 1 : newest.getWorkflowVersion() + 1);
        row.setStatus(off ? Workflow.DISABLED : Workflow.PUBLISHED);
        row.setChecksum(file.checksum());
        row.setDescription(file.definition().description());
        row.setDefinition(pretty(file.json()));
        row.setEditor(Workflow.JSON);
        row.setRoute(WorkflowEditor.describe(mapper.readTree(file.json())));
        Workflow saved = workflows.insert(BaobabConstants.Resources.WORKFLOW, row);
        byRecord.put(saved.getName(), file.definition());
        log.info("{} workflow {} version {} from {}/{}", off ? "Added (disabled)" : "Published", saved.getWorkflowName(),
                saved.getWorkflowVersion(), file.app(), file.file());
    }

    /** Workflow files on the classpath (apps built into the server), then installed app folders; the folder wins. */
    List<WorkspaceAppResourceLoader.AppRoleFile> files() {
        Map<String, WorkspaceAppResourceLoader.AppRoleFile> byName = new LinkedHashMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(PATTERN)) {
                String fileName = resource.getFilename() == null ? "" : resource.getFilename();
                byName.put(fileName, new WorkspaceAppResourceLoader.AppRoleFile("classpath", fileName, mapper.readTree(resource.getInputStream())));
            }
        } catch (IOException exception) {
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

    /** Checksum of a definition, as stored on its Workflow record. */
    /** The definition indented, as the form's code editor shows it. */
    private String pretty(String json) {
        return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(mapper.readTree(json));
    }

    static String checksum(String json) {
        return sha256(json);
    }
}
