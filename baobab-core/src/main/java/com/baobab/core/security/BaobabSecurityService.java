package com.baobab.core.security;

import com.baobab.core.context.BaobabLocal;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class BaobabSecurityService {

    public static final String ROLE_SYSTEM_MANAGER = "System Manager";
    public static final String ROLE_DEVELOPER = "Developer";
    public static final String ADMIN_EMAIL = "admin@baobab.local";
    public static final String DEVELOPER_EMAIL = "developer@baobab.local";
    public static final List<String> COMPATIBILITY_SEED_TENANTS = List.of(
            BaobabConstants.DEFAULT_TENANT,
            "tenant-alpha");

    private final DocumentService<BaobabDocument> documentService;
    private final BResourceRegistry resourceRegistry;
    private final BaobabAppRegistry appRegistry;

    public BaobabSecurityService(
            DocumentService<BaobabDocument> documentService,
            BResourceRegistry resourceRegistry,
            BaobabAppRegistry appRegistry) {
        this.documentService = documentService;
        this.resourceRegistry = resourceRegistry;
        this.appRegistry = appRegistry;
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
        TenantExecution previous = TenantContext.current().orElse(null);
        TenantContext.setCurrent(new TenantExecution(effectiveTenant, effectiveActor, Set.of(), true));
        try {
            if (systemMode) {
                return buildSystemSnapshot(effectiveTenant, effectiveActor);
            }

            Optional<BaobabDocument> user = resolveUser(effectiveActor);
            List<String> roles = resolveRoleNames(user.orElse(null));
            if (roles.contains(ROLE_SYSTEM_MANAGER) || roles.contains(ROLE_DEVELOPER)) {
                return buildSuperuserSnapshot(effectiveTenant, effectiveActor, user.orElse(null), roles);
            }

            Map<String, BaobabModulePermission> modulePermissions = new LinkedHashMap<>();
            Map<String, BaobabDocumentPermission> documentPermissions = new LinkedHashMap<>();
            mergeRolePermissions(user.orElse(null), roles, modulePermissions, documentPermissions);
            ensureModuleVisibilityForDocumentPermissions(documentPermissions, modulePermissions);

            BaobabCurrentUser currentUser = buildCurrentUser(effectiveActor, user.orElse(null), roles);
            return new BaobabSecuritySnapshot(
                    effectiveTenant,
                    false,
                    currentUser,
                    Map.copyOf(modulePermissions),
                    Map.copyOf(documentPermissions));
        } finally {
            if (previous != null) {
                TenantContext.setCurrent(previous);
            } else {
                TenantContext.clear();
            }
        }
    }

    public boolean hasDocumentPermission(String documentType, String action) {
        TenantExecution execution = TenantContext.current().orElse(null);
        if (execution != null && execution.systemMode()) {
            return true;
        }
        return currentSnapshot().canAccessDocument(documentType, action);
    }

    public boolean hasModuleAccess(String moduleId) {
        TenantExecution execution = TenantContext.current().orElse(null);
        if (execution != null && execution.systemMode()) {
            return true;
        }
        return currentSnapshot().canAccessModule(moduleId);
    }

    public Map<String, Object> buildRuntimeMetadata(String documentType) {
        BaobabSecuritySnapshot snapshot = currentSnapshot();
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        Map<String, Object> baobab = new LinkedHashMap<>();
        baobab.put("currentUser", snapshot.currentUser());
        baobab.put("tenant", Map.of("id", snapshot.tenantId()));
        baobab.put("permissions", Map.of(
                "modules", snapshot.modules(),
                "documents", snapshot.documents()));
        baobab.put("module", definition.module());
        baobab.put("documentType", documentType);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("currentUser", snapshot.currentUser());
        metadata.put("tenant", Map.of("id", snapshot.tenantId()));
        metadata.put("permissions", Map.of(
                "modules", snapshot.modules(),
                "documents", snapshot.documents()));
        metadata.put("document_type", documentType);
        metadata.put("module", definition.module());
        metadata.put("baobab", baobab);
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

    private BaobabSecuritySnapshot buildSystemSnapshot(String tenantId, String actor) {
        return buildSuperuserSnapshot(tenantId, actor, null, List.of(ROLE_SYSTEM_MANAGER));
    }

    private BaobabSecuritySnapshot buildSuperuserSnapshot(
            String tenantId,
            String actor,
            BaobabDocument user,
            List<String> roles) {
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
                Map.copyOf(documents));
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

    private List<String> resolveRoleNames(BaobabDocument user) {
        if (user == null) {
            return List.of();
        }
        Object primaryRoleValue = user.getData().get("primary_role");
        if (primaryRoleValue == null) {
            return List.of();
        }
        return resolveRoleName(primaryRoleValue)
                .map(List::of)
                .orElseGet(List::of);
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

    private void mergeRolePermissions(
            BaobabDocument user,
            List<String> roles,
            Map<String, BaobabModulePermission> modulePermissions,
            Map<String, BaobabDocumentPermission> documentPermissions) {
        if (user == null || roles.isEmpty()) {
            return;
        }

        Object primaryRoleValue = user.getData().get("primary_role");
        if (primaryRoleValue == null) {
            return;
        }

        UUID roleId = parseUuid(primaryRoleValue).orElse(null);
        if (roleId == null) {
            return;
        }

        List<BaobabDocument> permissionRows = documentService.getList(
                BaobabConstants.Resources.ROLE_PERMISSION,
                List.of(new FilterCriterion("role", SqlFilterOperator.EQ, roleId)),
                1000,
                0);

        for (BaobabDocument permissionRow : permissionRows) {
            String module = stringValue(permissionRow, "module");
            String documentType = stringValue(permissionRow, "document_type");
            boolean hasAccess = booleanValue(permissionRow, "has_access");
            boolean hasRead = booleanValue(permissionRow, "has_read");
            boolean hasCreate = booleanValue(permissionRow, "has_create");
            boolean hasWrite = booleanValue(permissionRow, "has_write");
            boolean hasDelete = booleanValue(permissionRow, "has_delete");
            boolean canDesign = booleanValue(permissionRow, "can_design");

            if (!module.isBlank()) {
                modulePermissions.merge(
                        module,
                        new BaobabModulePermission(hasAccess, canDesign),
                        BaobabModulePermission::merge);
            }
            if (!documentType.isBlank()) {
                BaobabDocumentPermission nextPermission = new BaobabDocumentPermission(
                        hasAccess || hasRead || hasCreate || hasWrite || hasDelete || canDesign,
                        hasRead,
                        hasCreate,
                        hasWrite,
                        hasDelete,
                        canDesign);
                documentPermissions.merge(documentType, nextPermission, BaobabDocumentPermission::merge);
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
        Object value = document.getData().get(fieldname);
        return value == null ? "" : value.toString().trim();
    }

    private boolean booleanValue(BaobabDocument document, String fieldname) {
        Object value = document.getData().get(fieldname);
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

    private Optional<UUID> parseUuid(Object value) {
        if (value == null) {
            return Optional.empty();
        }
        if (value instanceof UUID uuid) {
            return Optional.of(uuid);
        }
        try {
            return Optional.of(UUID.fromString(value.toString()));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }
}
