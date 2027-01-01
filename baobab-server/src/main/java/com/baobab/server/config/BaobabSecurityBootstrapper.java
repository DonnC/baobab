package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabDocumentPermission;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;
import java.util.TreeSet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
@Order(225)
@Slf4j
public class BaobabSecurityBootstrapper implements ApplicationRunner {

    private final DocumentService<BaobabDocument> documentService;
    private final BResourceRegistry resourceRegistry;
    private final BaobabAppRegistry appRegistry;
    private final boolean seedDemoCredentials;
    private final Environment environment;
    /** Rule targets each role already has, loaded once per role instead of once per document. */
    private final Map<UUID, Set<String>> seededTargets = new HashMap<>();

    public BaobabSecurityBootstrapper(
            DocumentService<BaobabDocument> documentService,
            BResourceRegistry resourceRegistry,
            BaobabAppRegistry appRegistry,
            @Value("${baobab.security.seed-demo-users:false}") boolean seedDemoCredentials,
            Environment environment) {
        this.documentService = documentService;
        this.resourceRegistry = resourceRegistry;
        this.appRegistry = appRegistry;
        this.seedDemoCredentials = seedDemoCredentials;
        this.environment = environment;
    }

    @Override
    public synchronized void run(ApplicationArguments args) {
        seededTargets.clear();
        if (seedDemoCredentials && !environment.acceptsProfiles(Profiles.of("local", "test", "load-test", "baobab-test"))) {
            throw new IllegalStateException("Demo credentials require a local or isolated test profile.");
        }
        List<String> tenants = seedDemoCredentials ? BaobabSecurityService.COMPATIBILITY_SEED_TENANTS : List.of("default");
        for (String tenantId : tenants) {
            seedTenantSecurity(tenantId);
        }
    }

    private void seedTenantSecurity(String tenantId) {
        TenantContext.runAs(new TenantExecution(
                tenantId,
                BaobabSecurityService.ADMIN_EMAIL,
                Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER),
                true), () -> {
            UUID systemManagerRoleId = upsertRole(
                    tenantId,
                    BaobabSecurityService.ROLE_SYSTEM_MANAGER,
                    "Full framework administration and unrestricted access.");
            UUID developerRoleId = upsertRole(
                    tenantId,
                    BaobabSecurityService.ROLE_DEVELOPER,
                    "Desk authoring, runtime design, and broad document management.");

            upsertUser(
                    tenantId,
                    BaobabSecurityService.ADMIN_EMAIL,
                    "Admin",
                    "User",
                    "Admin User",
                    systemManagerRoleId);
            upsertUser(
                    tenantId,
                    BaobabSecurityService.DEVELOPER_EMAIL,
                    "Developer",
                    "User",
                    "Developer User",
                    developerRoleId);

            upsertDeveloperPermissions(developerRoleId);
            log.info("Security bootstrap ensured default users and roles for tenant {}", tenantId);
        });
    }

    /** The tenants whose security this bootstrapper seeds on start. */
    public List<String> seededTenants() {
        return seedDemoCredentials ? BaobabSecurityService.COMPATIBILITY_SEED_TENANTS : List.of("default");
    }

    /**
     * Ensures a role exists in {@code tenantId} with module access and read-only access to {@code documentTypes},
     * for framework features that ship their own roles. Rules an administrator already has are never changed.
     */
    public synchronized void ensureReadRole(String tenantId, String roleName, String description, String module, List<String> documentTypes) {
        TenantContext.runAs(new TenantExecution(tenantId, BaobabSecurityService.ADMIN_EMAIL,
                Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () -> {
            UUID roleId = upsertRole(tenantId, roleName, description);
            upsertRolePermission(roleId, module, null, true, false, false, false, false, false);
            for (String documentType : documentTypes)
                upsertRolePermission(roleId, module, documentType, true, true, false, false, false, false);
        });
    }

    /** One grant a shipped role carries: a module's access, or a document's operations and actions. */
    public record RoleGrant(
            String module,
            String documentType,
            boolean read,
            boolean create,
            boolean write,
            boolean delete,
            boolean design,
            Set<String> actions) {
    }

    /**
     * Ensures a role an app ships exists in {@code tenantId} with its grants. Only what is missing is added, so
     * Desk edits survive restarts and upgrades: a missing rule is created; on an existing rule only actions the
     * app has never shipped there before are added (an upgrade's new actions), never ones an administrator
     * took away. Rules remember what the app shipped in {@code shipped_actions}.
     *
     * @return the number of rules added or given new actions
     */
    public synchronized int ensureRole(String tenantId, String roleName, String description, List<RoleGrant> grants) {
        return TenantContext.callAs(new TenantExecution(tenantId, BaobabSecurityService.ADMIN_EMAIL,
                Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () -> {
            UUID roleId = upsertRole(tenantId, roleName, description == null ? "" : description);
            int added = 0;
            for (RoleGrant grant : grants) {
                Set<String> actions = grant.actions() == null ? Set.of() : grant.actions();
                if (upsertRolePermission(roleId, grant.module(), grant.documentType(), true, grant.read(),
                        grant.create(), grant.write(), grant.delete(), grant.design(), actions)
                        || shipNewActions(roleId, grant.module(), grant.documentType(), actions)) {
                    added++;
                }
            }
            return added;
        });
    }

    private UUID upsertRole(String tenantId, String roleName, String description) {
        Optional<BaobabDocument> existing = documentService.getDocument(BaobabConstants.Resources.ROLE, roleName);
        if (existing.isPresent()) {
            return existing.get().getId();
        }
        GenericDocument role = new GenericDocument();
        role.setResourceType(BaobabConstants.Resources.ROLE);
        existing.ifPresent(current -> {
            role.setId(current.getId());
            role.setName(current.getName());
        });
        documentService.hydrateDocument(BaobabConstants.Resources.ROLE, role, Map.of(
                "role_name", roleName,
                "description", description));
        BaobabDocument saved = existing.isPresent()
                ? documentService.save(role)
                : documentService.insert(BaobabConstants.Resources.ROLE, role);
        return saved.getId();
    }

    private UUID upsertUser(
            String tenantId,
            String email,
            String firstName,
            String lastName,
            String displayName,
            UUID primaryRoleId) {
        Optional<BaobabDocument> existing = documentService.getDocument(BaobabConstants.Resources.USER, email);
        // The example account is user-owned after its first creation. Never reactivate, re-grant
        // privileges or reset machine credentials/profile fields on a normal restart.
        if (existing.isPresent() && BaobabSecurityService.DEVELOPER_EMAIL.equals(email)) {
            return existing.get().getId();
        }
        if (existing.isPresent()) {
            Map<String, Object> current = documentService.toDocumentMap(BaobabConstants.Resources.USER, existing.get());
            if (email.equals(current.get("email")) && Boolean.TRUE.equals(current.get("enabled"))
                    && "Active".equals(current.get("status"))
                    && primaryRoleId.toString().equals(String.valueOf(current.get("primary_role")))) {
                return existing.get().getId(); // No write, audit/version churn or timestamp change on a healthy restart.
            }
        }
        GenericDocument user = new GenericDocument();
        user.setResourceType(BaobabConstants.Resources.USER);
        existing.ifPresent(current -> {
            // An upsert must not erase fields omitted from the seed payload (notably hashes).
            documentService.hydrateDocument(BaobabConstants.Resources.USER, user,
                    documentService.toDocumentMap(BaobabConstants.Resources.USER, current));
            user.setId(current.getId());
            user.setName(current.getName());
        });
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("email", email);
        if (existing.isEmpty()) {
            payload.put("first_name", firstName);
            payload.put("last_name", lastName);
            payload.put("display_name", displayName);
        }
        payload.put("enabled", true);
        payload.put("status", "Active");
        payload.put("primary_role", primaryRoleId);
        if (seedDemoCredentials && BaobabSecurityService.DEVELOPER_EMAIL.equalsIgnoreCase(email)) {
            payload.put("client_auth_enabled", true);
            payload.put("client_id", "developer-client");
            payload.put("client_label", "Developer API Client");
            if (existing.isEmpty() || stringValue(existing.get(), "client_secret_hash").isBlank()) {
                payload.put("client_secret", "developer-secret");
            }
        }
        documentService.hydrateDocument(BaobabConstants.Resources.USER, user, payload);
        BaobabDocument saved = existing.isPresent()
                ? documentService.save(user)
                : documentService.insert(BaobabConstants.Resources.USER, user);
        return saved.getId();
    }

    /**
     * Grants the Developer role the startup permissions for a document registered at runtime, in the
     * current tenant. Without this, a document authored in Desk is unusable until the next restart.
     */
    public synchronized void ensureDeveloperPermissions(BResourceDefinition definition) {
        seededTargets.clear(); // Administrators may have changed rules since the last pass.
        String tenantId = TenantContext.current()
                .map(TenantExecution::tenantId)
                .orElse(BaobabConstants.DEFAULT_TENANT);
        TenantContext.runAs(new TenantExecution(
                tenantId,
                BaobabSecurityService.ADMIN_EMAIL,
                Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER),
                true), () -> {
            documentService.getDocument(BaobabConstants.Resources.ROLE, BaobabSecurityService.ROLE_DEVELOPER)
                    .ifPresent(role -> upsertRolePermission(
                            role.getId(), definition.module(), definition.resourceName(),
                            true, true, true, true, true, true));
        });
    }

    private void upsertDeveloperPermissions(UUID developerRoleId) {
        for (BaobabAppManifest appManifest : appRegistry.listAll()) {
            // Developers design apps: with module design they can add an app's first document in Desk.
            upsertRolePermission(
                    developerRoleId,
                    appManifest.appId(),
                    null,
                    true,
                    false,
                    false,
                    false,
                    false,
                    true);
        }
        upsertRolePermission(
                developerRoleId,
                "core",
                null,
                true,
                false,
                false,
                false,
                false,
                false);

        for (BResourceDefinition definition : resourceRegistry.listAll()) {
            upsertRolePermission(
                    developerRoleId,
                    definition.module(),
                    definition.resourceName(),
                    true,
                    true,
                    true,
                    true,
                    true,
                    true);
        }
    }

    private void upsertRolePermission(
            UUID roleId,
            String module,
            String documentType,
            boolean hasAccess,
            boolean hasRead,
            boolean hasCreate,
            boolean hasWrite,
            boolean hasDelete,
            boolean canDesign) {
        upsertRolePermission(roleId, module, documentType, hasAccess, hasRead, hasCreate, hasWrite, hasDelete, canDesign, Set.of());
    }

    private boolean upsertRolePermission(
            UUID roleId,
            String module,
            String documentType,
            boolean hasAccess,
            boolean hasRead,
            boolean hasCreate,
            boolean hasWrite,
            boolean hasDelete,
            boolean canDesign,
            Set<String> actions) {
        Set<String> targets = seededTargets.computeIfAbsent(roleId, this::existingTargets);
        if (!targets.add(target(module, documentType))) {
            return false; // Preserve administrator-edited permissions; seed only missing definitions.
        }
        GenericDocument permission = new GenericDocument();
        permission.setResourceType(BaobabConstants.Resources.ROLE_PERMISSION);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("role", roleId);
        payload.put("module", module);
        payload.put("document_type", documentType);
        payload.put("has_access", hasAccess);
        payload.put("has_read", hasRead);
        payload.put("has_create", hasCreate);
        payload.put("has_write", hasWrite);
        payload.put("has_delete", hasDelete);
        payload.put("can_design", canDesign);
        if (!actions.isEmpty()) {
            payload.put("actions", String.join("\n", new TreeSet<>(actions)));
            payload.put("shipped_actions", String.join("\n", new TreeSet<>(actions)));
        }
        documentService.hydrateDocument(BaobabConstants.Resources.ROLE_PERMISSION, permission, payload);
        documentService.insert(BaobabConstants.Resources.ROLE_PERMISSION, permission);
        return true;
    }

    /**
     * Adds to an existing rule the actions its app ships that it has not shipped there before. A rule from
     * before apps recorded what they shipped gets the file's actions once.
     */
    private boolean shipNewActions(UUID roleId, String module, String documentType, Set<String> actions) {
        if (documentType == null || actions.isEmpty()) {
            return false;
        }
        List<BaobabDocument> rules = documentService.getList(BaobabConstants.Resources.ROLE_PERMISSION, List.of(
                new FilterCriterion("role", SqlFilterOperator.EQ, roleId),
                new FilterCriterion("document_type", SqlFilterOperator.EQ, documentType)), 10, 0);
        BaobabDocument rule = rules.stream()
                .filter(candidate -> Objects.equals(stringValue(candidate, "module"), module))
                .findFirst().orElse(null);
        if (rule == null) {
            return false;
        }
        Set<String> shipped = BaobabDocumentPermission.parseActions(rule.fieldValue("shipped_actions"));
        Set<String> fresh = new TreeSet<>(actions);
        fresh.removeAll(shipped);
        if (fresh.isEmpty()) {
            return false;
        }
        Set<String> held = BaobabDocumentPermission.parseActions(rule.fieldValue("actions"));
        held.addAll(fresh);
        shipped.addAll(actions);
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("actions", String.join("\n", held));
        changes.put("shipped_actions", String.join("\n", shipped));
        documentService.hydrateDocument(BaobabConstants.Resources.ROLE_PERMISSION, rule, changes);
        documentService.save(rule);
        return true;
    }

    /** Every rule the role has, page by page: a role may hold more rules than one page. */
    private Set<String> existingTargets(UUID roleId) {
        List<FilterCriterion> filters = List.of(new FilterCriterion("role", SqlFilterOperator.EQ, roleId));
        Set<String> targets = new HashSet<>();
        int page = 1000;
        for (int offset = 0; ; offset += page) {
            List<BaobabDocument> rows = documentService.getList(BaobabConstants.Resources.ROLE_PERMISSION, filters, page, offset);
            rows.forEach(row -> targets.add(target(stringValue(row, "module"), stringValue(row, "document_type"))));
            if (rows.size() < page) {
                return targets;
            }
        }
    }

    private static String target(String module, String documentType) {
        return (module == null ? "" : module) + "|" + (documentType == null ? "" : documentType);
    }

    private String stringValue(BaobabDocument document, String fieldname) {
        Object value = document.getData().get(fieldname);
        return value == null ? "" : value.toString();
    }
}
