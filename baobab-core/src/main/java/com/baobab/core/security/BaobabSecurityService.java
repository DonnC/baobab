package com.baobab.core.security;

import com.baobab.core.context.BaobabExecution;
import com.baobab.core.context.BaobabLocal;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.User;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUuidUtils;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;


@Service
public class BaobabSecurityService {

    public static final String ROLE_SYSTEM_MANAGER = "System Manager";
    public static final String ROLE_DEVELOPER = "Developer";
    public static final String ADMIN_EMAIL = "admin@baobab.local";
    public static final String DEVELOPER_EMAIL = "developer@baobab.local";
    public static final String LOCAL_IDENTITY_SOURCE = "local";
    private static final Duration MACHINE_CLIENT_TOUCH_INTERVAL = Duration.ofMinutes(10);
    public static final List<String> COMPATIBILITY_SEED_TENANTS = List.of(
            BaobabConstants.DEFAULT_TENANT,
            "tenant-alpha");

    private final DocumentService<BaobabDocument> documentService;
    private final BResourceRegistry resourceRegistry;
    private final BaobabAppRegistry appRegistry;
    private final PasswordEncoder passwordEncoder;
    private final BaobabPermissionCache permissionCache;
    private final Map<UUID, Instant> machineClientLastTouched = new ConcurrentHashMap<>();

    public BaobabSecurityService(
            DocumentService<BaobabDocument> documentService,
            BResourceRegistry resourceRegistry,
            BaobabAppRegistry appRegistry,
            PasswordEncoder passwordEncoder,
            BaobabPermissionCache permissionCache) {
        this.documentService = documentService;
        this.resourceRegistry = resourceRegistry;
        this.appRegistry = appRegistry;
        this.passwordEncoder = passwordEncoder;
        this.permissionCache = permissionCache;
    }

    public BaobabSecuritySnapshot currentSnapshot() {
        return BaobabSecurityContextHolder.current()
                .orElseGet(() -> {
                    TenantExecution execution = TenantContext.current()
                            .orElse(new TenantExecution(
                                    BaobabConstants.DEFAULT_TENANT,
                                    BaobabConstants.DEFAULT_ACTOR,
                                    Set.of(),
                                    true));
                    return resolveSnapshot(execution.tenantId(), execution.userId(), execution.systemMode());
                });
    }

    public BaobabSecuritySnapshot resolveSnapshot(String tenantId, String actor, boolean systemMode) {
        String effectiveTenant = tenantId == null || tenantId.isBlank() ? BaobabConstants.DEFAULT_TENANT : tenantId;
        String effectiveActor = actor == null || actor.isBlank() ? BaobabConstants.DEFAULT_ACTOR : actor;
        if (systemMode) {
            return buildSystemSnapshot(effectiveTenant, effectiveActor);
        }
        return permissionCache.get(cacheKey("user", effectiveTenant, effectiveActor),
                () -> resolveFreshSnapshot(effectiveTenant, effectiveActor));
    }

    /** Resolve persisted membership and grants now, for delegated background work. */
    public BaobabSecuritySnapshot resolveFreshSnapshot(String effectiveTenant, String effectiveActor) {
        return TenantContext.callAs(new TenantExecution(effectiveTenant, effectiveActor, Set.of(), true), () -> {
            Optional<BaobabDocument> user = resolveUser(effectiveActor);
            List<ResolvedRole> resolvedRoles = resolveRoles(user.orElse(null));
            List<String> roles = resolvedRoles.stream().map(ResolvedRole::name).toList();
            if (roles.contains(ROLE_SYSTEM_MANAGER)) {
                return buildSuperuserSnapshot(effectiveTenant, effectiveActor, user.orElse(null), roles, principals(user, resolvedRoles));
            }

            Map<String, BaobabModulePermission> modulePermissions = new LinkedHashMap<>();
            Map<String, BaobabDocumentPermission> documentPermissions = new LinkedHashMap<>();
            mergeRolePermissions(resolvedRoles, modulePermissions, documentPermissions);
            applyDeveloperGrants(roles, modulePermissions, documentPermissions);
            ensureModuleVisibilityForDocumentPermissions(documentPermissions, modulePermissions);
            applyEveryoneGrants(documentPermissions);

            BaobabCurrentUser currentUser = buildCurrentUser(effectiveActor, user.orElse(null), roles);
            return new BaobabSecuritySnapshot(
                    effectiveTenant,
                    false,
                    currentUser,
                    Map.copyOf(modulePermissions),
                    Map.copyOf(documentPermissions),
                    principals(user, resolvedRoles));
        });
    }

    /**
     * Runs {@code work} with the permissions a user has now, then restores the caller. Refuses someone who is not an
     * active user. For work done on their behalf, such as a job they submitted, and for asking what they may do.
     */
    public <T> T callAsUser(String tenantId, String actor, Supplier<T> work) {
        BaobabSecuritySnapshot snapshot = resolveFreshSnapshot(tenantId, actor);
        if (!isActiveUser(snapshot)) {
            throw new BaobabPermissionDeniedException(actor + " is no longer an active user");
        }
        return BaobabExecution.current()
                .withTenant(new TenantExecution(tenantId, snapshot.currentUser().actor(), Set.copyOf(snapshot.roles()), false))
                .withUser(BaobabLocal.Context.builder().tenantId(tenantId).userEmail(snapshot.currentUser().actor())
                        .userName(snapshot.currentUser().actor()).roles(new ArrayList<>(snapshot.roles())).build())
                .withPermissions(snapshot)
                .call(work::get);
    }

    /**
     * Runs {@code work} as the workspace itself: every record of {@code tenantId}, as the framework reads, with no
     * person's rights. For trusted framework and app work a person chose on purpose, such as a report schedule that
     * runs as the workspace.
     *
     * <pre>{@code
     * long open = security.callAsWorkspace(tenant, () -> Baobab.count("Invoice", filters));
     * }</pre>
     */
    public <T> T callAsWorkspace(String tenantId, Supplier<T> work) {
        TenantExecution workspace = TenantContext.system(tenantId);
        return BaobabExecution.current()
                .withTenant(workspace)
                .withUser(BaobabLocal.Context.builder().tenantId(workspace.tenantId()).userEmail(workspace.userId())
                        .userName(workspace.userId()).roles(new ArrayList<>()).build())
                .withPermissions(null)
                .call(work::get);
    }

    /** Interactive sessions can be disabled without removing the same User's API credentials. */
    public boolean isInteractiveLoginEnabled(BaobabAuthenticatedUser identity) {
        return TenantContext.callAs(TenantContext.system(identity.tenantId()), () ->
                resolveUser(identity.username()).map(user -> !Boolean.FALSE.equals(user.getData().get(BaobabUserFields.LOGIN_ENABLED))).orElse(true));
    }

    /** Whether a snapshot belongs to a user who may still act: present, enabled and Active. */
    public static boolean isActiveUser(BaobabSecuritySnapshot snapshot) {
        BaobabCurrentUser user = snapshot == null ? null : snapshot.currentUser();
        return user != null && user.enabled() && "Active".equals(user.status());
    }

    private static final Set<String> CHANGES = Set.of("CREATE", "WRITE", "DELETE", "DESIGN");
    private volatile BiPredicate<String, String> changeGuard;

    /**
     * Installs a check asked before a person may create, change, delete or design a record. When it answers true the
     * change is paused (maintenance, for one): the permission question answers no, so screens hide their Save and a
     * real change is refused. Asking never throws, because reads ask these questions too (a form's buttons, a list's
     * rows). The framework's own trusted work never reaches it.
     */
    public void guardChanges(BiPredicate<String, String> guard) {
        this.changeGuard = guard;
    }

    public boolean hasDocumentPermission(String documentType, String action) {
        TenantExecution execution = TenantContext.current().orElse(null);
        if (execution != null && execution.systemMode()) {
            return true;
        }
        BiPredicate<String, String> guard = changeGuard;
        if (guard != null && action != null && CHANGES.contains(action.toUpperCase(Locale.ROOT))
                && guard.test(documentType, action)) return false;
        return currentSnapshot().canAccessDocument(documentType, action);
    }

    public boolean hasDocumentReadAccess(String documentType) {
        return hasDocumentPermission(documentType, "READ");
    }

    public boolean hasModuleAccess(String moduleId) {
        TenantExecution execution = TenantContext.current().orElse(null);
        if (execution != null && execution.systemMode()) {
            return true;
        }
        return currentSnapshot().canAccessModule(moduleId);
    }

    /**
     * Who is working, where, and on what, for a form or page script. The caller's permissions for every app and
     * document are not repeated here: they are in {@code GET /api/system/status}, which a client loads once.
     */
    public Map<String, Object> buildRuntimeMetadata(String documentType) {
        BaobabSecuritySnapshot snapshot = currentSnapshot();
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("currentUser", snapshot.currentUser());
        metadata.put("tenant", Map.of("id", snapshot.tenantId()));
        metadata.put("document_type", documentType);
        metadata.put("module", definition.module());
        return metadata;
    }

    public List<String> visibleApps() {
        BaobabSecuritySnapshot snapshot = currentSnapshot();
        return appRegistry.listAll().stream()
                .map(BaobabAppManifest::appId)
                .filter(snapshot::canAccessModule)
                .sorted()
                .toList();
    }

    public List<String> visibleDocuments() {
        BaobabSecuritySnapshot snapshot = currentSnapshot();
        return resourceRegistry.listAll().stream()
                .map(BResourceDefinition::resourceName)
                .filter(snapshot.visibleDocuments()::contains)
                .sorted()
                .toList();
    }

    public boolean hasAuthoringAccess() {
        BaobabSecuritySnapshot snapshot = currentSnapshot();
        if (snapshot.systemMode()) {
            return true;
        }
        if (snapshot.roles().contains(ROLE_SYSTEM_MANAGER) || snapshot.roles().contains(ROLE_DEVELOPER)) {
            return true;
        }
        return snapshot.modules().values().stream().anyMatch(BaobabModulePermission::design)
                || snapshot.documents().values().stream().anyMatch(BaobabDocumentPermission::design);
    }

    /**
     * Design rights on one document: its own grant, its module's grant or the Developer role.
     * A document that does not exist yet needs a design right somewhere.
     */
    public boolean canDesign(String documentType) {
        BaobabSecuritySnapshot snapshot = currentSnapshot();
        if (snapshot.systemMode() || snapshot.roles().contains(ROLE_DEVELOPER)) {
            return true;
        }
        Optional<BResourceDefinition> definition = resourceRegistry.find(documentType);
        if (definition.isEmpty()) {
            return hasAuthoringAccess();
        }
        return snapshot.canAccessDocument(documentType, "DESIGN")
                || snapshot.canDesignModule(definition.get().module());
    }

    public Optional<BaobabSecuritySnapshot> resolveMachineClientSnapshot(String tenantId, String clientId, String clientSecret) {
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
            return Optional.empty();
        }

        String effectiveTenant = tenantId == null || tenantId.isBlank() ? BaobabConstants.DEFAULT_TENANT : tenantId;
        return TenantContext.callAs(new TenantExecution(effectiveTenant, BaobabConstants.DEFAULT_ACTOR, Set.of(), true), () -> {
            Optional<BaobabDocument> user = resolveMachineClientUser(clientId.trim(), clientSecret.trim());
            if (user.isEmpty()) {
                return Optional.empty();
            }
            String actor = stringValue(user.get(), "email");
            if (actor.isBlank()) {
                return Optional.empty();
            }
            touchMachineClientLastUsed(user.get());
            return Optional.of(resolveSnapshot(effectiveTenant, actor, false));
        });
    }

    /**
     * Machine clients are verified once per cache period: checking a BCrypt hash on every request
     * costs tens of milliseconds. The key holds a digest of the secret, never the secret itself.
     */
    public Optional<BaobabSecuritySnapshot> resolveMachineClientSnapshotCached(String tenantId, String clientId, String clientSecret) {
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
            return Optional.empty();
        }
        String effectiveTenant = tenantId == null || tenantId.isBlank() ? BaobabConstants.DEFAULT_TENANT : tenantId;
        return permissionCache.get(cacheKey("client", effectiveTenant, clientId.trim(), sha256(clientSecret.trim())),
                () -> resolveMachineClientSnapshot(effectiveTenant, clientId, clientSecret));
    }

    private BaobabSecuritySnapshot buildSystemSnapshot(String tenantId, String actor) {
        return buildSuperuserSnapshot(tenantId, actor, null, List.of(ROLE_SYSTEM_MANAGER), Set.of());
    }

    private BaobabSecuritySnapshot buildSuperuserSnapshot(
            String tenantId,
            String actor,
            BaobabDocument user,
            List<String> roles,
            Set<String> principals) {
        Map<String, BaobabModulePermission> modules = new LinkedHashMap<>();
        for (BaobabAppManifest app : appRegistry.listAll()) {
            modules.put(app.appId(), BaobabModulePermission.full());
        }
        modules.put("core", BaobabModulePermission.full());

        Map<String, BaobabDocumentPermission> documents = new LinkedHashMap<>();
        for (BResourceDefinition definition : resourceRegistry.listAll()) {
            documents.put(definition.resourceName(), BaobabDocumentPermission.full());
        }

        return new BaobabSecuritySnapshot(
                tenantId,
                true,
                buildCurrentUser(actor, user, roles),
                Map.copyOf(modules),
                Map.copyOf(documents),
                principals);
    }

    private static Set<String> principals(Optional<BaobabDocument> user, List<ResolvedRole> roles) {
        Set<String> ids = new TreeSet<>();
        user.map(BaobabDocument::getId).ifPresent(id -> ids.add(id.toString()));
        roles.forEach(role -> ids.add(role.id().toString()));
        return ids;
    }

    private Optional<BaobabDocument> resolveUser(String actor) {
        Optional<BaobabDocument> direct = documentService.getDocument(BaobabConstants.Resources.USER, actor);
        if (direct.isPresent()) {
            return direct;
        }

        List<BaobabDocument> matches = documentService.getList(
                BaobabConstants.Resources.USER,
                List.of(new FilterCriterion("email", SqlFilterOperator.EQ, actor)),
                1,
                0);
        return matches.stream().findFirst();
    }

    /** Resolve authorization from trusted provider roles, without requiring a local User mirror. */
    public BaobabSecuritySnapshot resolveAuthenticatedUserSnapshot(BaobabAuthenticatedUser identity) {
        Object localId = identity.metadata().get(BaobabUserFields.LOCAL_AUTHORIZATION_USER_ID);
        if (localId != null) {
            boolean matches = TenantContext.callAs(TenantContext.system(identity.tenantId()), () ->
                    resolveUser(identity.username()).map(user -> user.getId().toString().equals(localId.toString())).orElse(false));
            if (!matches) return new BaobabSecuritySnapshot(identity.tenantId(), false, null, Map.of(), Map.of());
            return resolveSnapshot(identity.tenantId(), identity.username(), false);
        }
        if (LOCAL_IDENTITY_SOURCE.equals(identity.metadata().get("source"))) {
            // Local accounts live in this tenant, so their current status and roles apply immediately.
            return resolveSnapshot(identity.tenantId(), identity.username(), false);
        }
        String roles = String.join(",", new TreeSet<>(identity.roles()));
        return permissionCache.get(cacheKey("provider", identity.tenantId(), identity.username(), roles),
                () -> resolveProviderSnapshot(identity));
    }

    private BaobabSecuritySnapshot resolveProviderSnapshot(BaobabAuthenticatedUser identity) {
        return TenantContext.callAs(new TenantExecution(identity.tenantId(), identity.username(), Set.of(), true), () -> {
            List<String> roles = identity.roles().stream().sorted().toList();
            BaobabCurrentUser current = new BaobabCurrentUser(identity.username(), identity.email(),
                    identity.displayName(), true, "Active", roles, roles.isEmpty() ? null : roles.get(0));
            List<ResolvedRole> resolved = new ArrayList<>();
            for (String role : roles) {
                for (BaobabDocument document : documentService.getList(BaobabConstants.Resources.ROLE,
                        List.of(new FilterCriterion("role_name", SqlFilterOperator.EQ, role)), 1, 0)) {
                    resolved.add(new ResolvedRole(document.getId(), role));
                }
            }
            Set<String> principals = principals(resolveUser(identity.username()), resolved);
            if (identity.roles().contains(ROLE_SYSTEM_MANAGER)) {
                var full = buildSuperuserSnapshot(identity.tenantId(), identity.username(), null, roles, principals);
                return new BaobabSecuritySnapshot(identity.tenantId(), full.systemMode(), current, full.modules(), full.documents(), principals);
            }
            Map<String, BaobabModulePermission> modules = new LinkedHashMap<>();
            Map<String, BaobabDocumentPermission> documents = new LinkedHashMap<>();
            mergeRolePermissions(resolved, modules, documents);
            applyDeveloperGrants(roles, modules, documents);
            ensureModuleVisibilityForDocumentPermissions(documents, modules);
            applyEveryoneGrants(documents);
            return new BaobabSecuritySnapshot(identity.tenantId(), false, current, Map.copyOf(modules), Map.copyOf(documents), principals);
        });
    }

    private List<ResolvedRole> resolveRoles(BaobabDocument user) {
        if (user == null) {
            return List.of();
        }

        Map<UUID, ResolvedRole> resolved = new LinkedHashMap<>();
        addResolvedRole(resolved, user.fieldValue("primary_role"));
        for (Map<String, Object> row : readTableRows(user, "role_assignments")) {
            addResolvedRole(resolved, row.get("role"));
        }
        return List.copyOf(resolved.values());
    }

    private void addResolvedRole(Map<UUID, ResolvedRole> resolved, Object roleValue) {
        Optional<UUID> roleId = BaobabUuidUtils.parseUuid(roleValue);
        if (roleId.isEmpty()) {
            return;
        }
        resolveRoleName(roleId.get()).ifPresent(roleName ->
                resolved.putIfAbsent(roleId.get(), new ResolvedRole(roleId.get(), roleName)));
    }

    private Optional<String> resolveRoleName(Object roleValue) {
        if (roleValue == null) {
            return Optional.empty();
        }
        String lookupKey = roleValue.toString();
        return documentService.getDocument(BaobabConstants.Resources.ROLE, lookupKey)
                .map(role -> stringValue(role, "role_name"))
                .filter(value -> !value.isBlank());
    }

    /**
     * Developers try every document action they build and may design every module, including an app added
     * since start, as {@link #canDesign} already allows. Which modules they see stays with their rules.
     */
    private void applyDeveloperGrants(
            List<String> roles,
            Map<String, BaobabModulePermission> modulePermissions,
            Map<String, BaobabDocumentPermission> documentPermissions) {
        if (!roles.contains(ROLE_DEVELOPER)) {
            return;
        }
        BaobabDocumentPermission everyAction = new BaobabDocumentPermission(
                false, false, false, false, false, false, Set.of(BaobabDocumentPermission.ALL_ACTIONS));
        documentPermissions.replaceAll((type, permission) -> permission.merge(everyAction));
        // Developers design every module they can reach; which modules they reach stays with the rules.
        modulePermissions.replaceAll((module, permission) -> permission.merge(new BaobabModulePermission(false, true)));
    }

    /**
     * What every signed-in person may do without a role saying so, because the records involved already decide it:
     * read and add comments (a comment follows its record, so only people who can open the record see or add one), and
     * keep their own approval delegations (a scope shows only their own; saving someone else's is refused). Given after
     * module visibility, so these alone add nothing to the sidebar.
     */
    private void applyEveryoneGrants(Map<String, BaobabDocumentPermission> documentPermissions) {
        documentPermissions.merge(BaobabConstants.Resources.COMMENT,
                new BaobabDocumentPermission(true, true, true, false, false, false), BaobabDocumentPermission::merge);
        documentPermissions.merge(BaobabConstants.Resources.WORKFLOW_DELEGATION,
                new BaobabDocumentPermission(true, true, true, true, false, false), BaobabDocumentPermission::merge);
    }

    private void mergeRolePermissions(
            List<ResolvedRole> roles,
            Map<String, BaobabModulePermission> modulePermissions,
            Map<String, BaobabDocumentPermission> documentPermissions) {
        if (roles.isEmpty()) {
            return;
        }

        for (ResolvedRole role : roles) {
            // Every row: a role may cover thousands of document types, and a missing row is a missing right.
            List<BaobabDocument> permissionRows = BaobabPages.all(
                    (filters, order, size) -> documentService.getList(BaobabConstants.Resources.ROLE_PERMISSION, filters, order, size, 0),
                    List.of(new FilterCriterion("role", SqlFilterOperator.EQ, role.id())));

            for (BaobabDocument permissionRow : permissionRows) {
                String module = stringValue(permissionRow, "module");
                String documentType = stringValue(permissionRow, "document_type");
                boolean hasAccess = booleanValue(permissionRow, "has_access");
                boolean hasRead = booleanValue(permissionRow, "has_read");
                boolean hasCreate = booleanValue(permissionRow, "has_create");
                boolean hasWrite = booleanValue(permissionRow, "has_write");
                boolean hasDelete = booleanValue(permissionRow, "has_delete");
                boolean canDesign = booleanValue(permissionRow, "can_design");
                Set<String> actions = BaobabDocumentPermission.parseActions(permissionRow.getData().get("actions"));

                if (!module.isBlank()) {
                    modulePermissions.merge(
                            module,
                            new BaobabModulePermission(hasAccess, canDesign),
                            BaobabModulePermission::merge);
                }
                if (!documentType.isBlank()) {
                    BaobabDocumentPermission nextPermission = new BaobabDocumentPermission(
                            hasAccess || hasRead || hasCreate || hasWrite || hasDelete || canDesign || !actions.isEmpty(),
                            hasRead || !actions.isEmpty(),
                            hasCreate,
                            hasWrite,
                            hasDelete,
                            canDesign,
                            actions);
                    documentPermissions.merge(documentType, nextPermission, BaobabDocumentPermission::merge);
                }
            }
        }
    }

    private void ensureModuleVisibilityForDocumentPermissions(
            Map<String, BaobabDocumentPermission> documentPermissions,
            Map<String, BaobabModulePermission> modulePermissions) {
        for (BResourceDefinition definition : resourceRegistry.listAll()) {
            BaobabDocumentPermission permission = documentPermissions.get(definition.resourceName());
            if (permission != null && permission.access()) {
                modulePermissions.merge(
                        definition.module(),
                        new BaobabModulePermission(true, false),
                        BaobabModulePermission::merge);
            }
        }
        propagateChildDocumentPermissions(documentPermissions);
    }

    private void propagateChildDocumentPermissions(Map<String, BaobabDocumentPermission> documentPermissions) {
        for (BResourceDefinition definition : resourceRegistry.listAll()) {
            BaobabDocumentPermission parentPermission = documentPermissions.get(definition.resourceName());
            if (parentPermission == null || !parentPermission.access()) {
                continue;
            }
            definition.fields().stream()
                    .filter(field -> field.fieldtype() != null && field.fieldtype().toValue().equals("table"))
                    .map(field -> field.options())
                    .filter(option -> option != null && !option.isBlank())
                    .forEach(childDocumentType -> documentPermissions.merge(
                            childDocumentType,
                            new BaobabDocumentPermission(
                                    parentPermission.access(),
                                    parentPermission.read(),
                                    parentPermission.create(),
                                    parentPermission.write(),
                                    parentPermission.delete(),
                                    false),
                            BaobabDocumentPermission::merge));
        }
    }

    private BaobabCurrentUser buildCurrentUser(String actor, BaobabDocument user, List<String> roles) {
        if (user == null) {
            return new BaobabCurrentUser(actor, actor, actor, false, "Unknown", roles, roles.isEmpty() ? null : roles.get(0));
        }
        return new BaobabCurrentUser(
                actor,
                stringValue(user, "email"),
                displayName(user),
                booleanValue(user, "enabled"),
                stringValue(user, "status"),
                roles,
                roles.isEmpty() ? null : roles.get(0));
    }

    private String displayName(BaobabDocument user) {
        String displayName = stringValue(user, "display_name");
        if (!displayName.isBlank()) {
            return displayName;
        }
        String firstName = stringValue(user, "first_name");
        String lastName = stringValue(user, "last_name");
        String fullName = (firstName + " " + lastName).trim();
        if (!fullName.isBlank()) {
            return fullName;
        }
        return stringValue(user, "email");
    }

    private String stringValue(BaobabDocument document, String fieldname) {
        Object value = document.fieldValue(fieldname);
        return value == null ? "" : value.toString().trim();
    }

    private boolean booleanValue(BaobabDocument document, String fieldname) {
        Object value = document.fieldValue(fieldname);
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        if (value == null) {
            return false;
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        return "1".equals(text) || "true".equals(text) || "yes".equals(text);
    }

    private Optional<BaobabDocument> resolveMachineClientUser(String clientId, String clientSecret) {
        Optional<BaobabDocument> directMatch = documentService.getList(
                        BaobabConstants.Resources.USER,
                        List.of(new FilterCriterion("client_id", SqlFilterOperator.EQ, clientId)),
                        20,
                        0).stream()
                .filter(candidate -> booleanValue(candidate, "enabled"))
                .filter(candidate -> booleanValue(candidate, "client_auth_enabled"))
                .filter(candidate -> matchesClientSecret(candidate, clientSecret))
                .findFirst();
        return directMatch;
    }

    /** Records machine-client use at most every ten minutes; a save per request would make every call a write. */
    private void touchMachineClientLastUsed(BaobabDocument user) {
        if (!(user instanceof User typedUser) || typedUser.getId() == null) {
            return;
        }
        Instant now = Instant.now();
        Instant previous = machineClientLastTouched.get(typedUser.getId());
        if (previous != null && previous.isAfter(now.minus(MACHINE_CLIENT_TOUCH_INTERVAL))) {
            return;
        }
        machineClientLastTouched.put(typedUser.getId(), now);
        typedUser.setClientLastUsedAt(LocalDateTime.now());
        documentService.save(typedUser);
    }

    private static String cacheKey(String... parts) {
        return String.join("\u0000", parts);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private boolean matchesClientSecret(BaobabDocument user, String providedSecret) {
        String storedHash = stringValue(user, "client_secret_hash");
        if (storedHash.isBlank()) {
            return false;
        }
        return passwordEncoder.matches(providedSecret, storedHash);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> readTableRows(BaobabDocument document, String fieldname) {
        Object value = document.fieldValue(fieldname);
        if (!(value instanceof List<?> rows)) {
            return List.of();
        }

        List<Map<String, Object>> normalized = new ArrayList<>(rows.size());
        for (Object row : rows) {
            if (row instanceof Map<?, ?> rawRow) {
                Map<String, Object> map = new LinkedHashMap<>();
                rawRow.forEach((key, rowValue) -> map.put(String.valueOf(key), rowValue));
                normalized.add(map);
                continue;
            }
            if (row instanceof BaobabDocument childDocument) {
                normalized.add(new LinkedHashMap<>(childDocument.getData()));
            }
        }
        return normalized;
    }

    private record ResolvedRole(UUID id, String name) {
    }
}
