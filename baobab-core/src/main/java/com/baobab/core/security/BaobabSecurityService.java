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
import com.baobab.core.utils.BaobabUuidUtils;
import org.springframework.stereotype.Service;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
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
    private final PasswordEncoder passwordEncoder;

    public BaobabSecurityService(
            DocumentService<BaobabDocument> documentService,
            BResourceRegistry resourceRegistry,
            BaobabAppRegistry appRegistry,
            PasswordEncoder passwordEncoder) {
        this.documentService = documentService;
        this.resourceRegistry = resourceRegistry;
        this.appRegistry = appRegistry;
        this.passwordEncoder = passwordEncoder;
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
            List<ResolvedRole> resolvedRoles = resolveRoles(user.orElse(null));
            List<String> roles = resolvedRoles.stream().map(ResolvedRole::name).toList();
            if (roles.contains(ROLE_SYSTEM_MANAGER)) {
                return buildSuperuserSnapshot(effectiveTenant, effectiveActor, user.orElse(null), roles);
            }

            Map<String, BaobabModulePermission> modulePermissions = new LinkedHashMap<>();
            Map<String, BaobabDocumentPermission> documentPermissions = new LinkedHashMap<>();
            mergeRolePermissions(resolvedRoles, modulePermissions, documentPermissions);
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

    public Optional<BaobabSecuritySnapshot> resolveMachineClientSnapshot(String tenantId, String clientId, String clientSecret) {
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
            return Optional.empty();
        }

        String effectiveTenant = tenantId == null || tenantId.isBlank() ? BaobabConstants.DEFAULT_TENANT : tenantId;
        TenantExecution previous = TenantContext.current().orElse(null);
        TenantContext.setCurrent(new TenantExecution(effectiveTenant, BaobabConstants.DEFAULT_ACTOR, Set.of(), true));
        try {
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
        } finally {
            if (previous != null) {
                TenantContext.setCurrent(previous);
            } else {
                TenantContext.clear();
            }
        }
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

    /** Resolve authorization from trusted provider roles, without requiring a local User mirror. */
    public BaobabSecuritySnapshot resolveAuthenticatedUserSnapshot(BaobabAuthenticatedUser identity) {
        TenantExecution previous = TenantContext.current().orElse(null);
        TenantContext.setCurrent(new TenantExecution(identity.tenantId(), identity.username(), Set.of(), true));
        try {
            List<String> roles = identity.roles().stream().sorted().toList();
            BaobabCurrentUser current = new BaobabCurrentUser(identity.username(), identity.email(),
                    identity.displayName(), true, "Active", roles, roles.isEmpty() ? null : roles.get(0));
            if (identity.roles().contains(ROLE_SYSTEM_MANAGER)) {
                var full = buildSuperuserSnapshot(identity.tenantId(), identity.username(), null, roles);
                return new BaobabSecuritySnapshot(identity.tenantId(), full.systemMode(), current, full.modules(), full.documents());
            }
            List<ResolvedRole> resolved = new ArrayList<>();
            for (String role : roles) {
                for (BaobabDocument document : documentService.getList(BaobabConstants.Resources.ROLE,
                        List.of(new FilterCriterion("role_name", SqlFilterOperator.EQ, role)), 1, 0)) {
                    resolved.add(new ResolvedRole(document.getId(), role));
                }
            }
            Map<String, BaobabModulePermission> modules = new LinkedHashMap<>();
            Map<String, BaobabDocumentPermission> documents = new LinkedHashMap<>();
            mergeRolePermissions(resolved, modules, documents);
            ensureModuleVisibilityForDocumentPermissions(documents, modules);
            return new BaobabSecuritySnapshot(identity.tenantId(), false, current, Map.copyOf(modules), Map.copyOf(documents));
        } finally {
            if (previous == null) TenantContext.clear(); else TenantContext.setCurrent(previous);
        }
    }

    private List<ResolvedRole> resolveRoles(BaobabDocument user) {
        if (user == null) {
            return List.of();
        }

        Map<UUID, ResolvedRole> resolved = new LinkedHashMap<>();
        addResolvedRole(resolved, readDocumentFieldValue(user, "primary_role"));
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

    private void mergeRolePermissions(
            List<ResolvedRole> roles,
            Map<String, BaobabModulePermission> modulePermissions,
            Map<String, BaobabDocumentPermission> documentPermissions) {
        if (roles.isEmpty()) {
            return;
        }

        for (ResolvedRole role : roles) {
            List<BaobabDocument> permissionRows = documentService.getList(
                    BaobabConstants.Resources.ROLE_PERMISSION,
                    List.of(new FilterCriterion("role", SqlFilterOperator.EQ, role.id())),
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
                    .forEach(childDoctype -> documentPermissions.merge(
                            childDoctype,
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
        Object value = readDocumentFieldValue(document, fieldname);
        return value == null ? "" : value.toString().trim();
    }

    private boolean booleanValue(BaobabDocument document, String fieldname) {
        Object value = readDocumentFieldValue(document, fieldname);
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
        if (directMatch.isPresent()) {
            return directMatch;
        }

        return documentService.getList(
                        BaobabConstants.Resources.USER,
                        List.of(),
                        500,
                        0).stream()
                .filter(candidate -> clientId.equals(stringValue(candidate, "client_id")))
                .filter(candidate -> booleanValue(candidate, "enabled"))
                .filter(candidate -> booleanValue(candidate, "client_auth_enabled"))
                .filter(candidate -> matchesClientSecret(candidate, clientSecret))
                .findFirst();
    }

    private Object readDocumentFieldValue(BaobabDocument document, String fieldname) {
        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
        String propertyName = toCamelCase(fieldname);
        if (wrapper.isReadableProperty(propertyName)) {
            Object propertyValue = wrapper.getPropertyValue(propertyName);
            if (propertyValue != null) {
                return propertyValue;
            }
        }
        return document.getData().get(fieldname);
    }

    private void touchMachineClientLastUsed(BaobabDocument user) {
        if (!(user instanceof com.baobab.core.document.User typedUser)) {
            return;
        }
        typedUser.setClientLastUsedAt(LocalDateTime.now());
        documentService.save(typedUser);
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
        Object value = readDocumentFieldValue(document, fieldname);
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

    private String toCamelCase(String value) {
        StringBuilder builder = new StringBuilder();
        boolean capitalizeNext = false;
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current == '_') {
                capitalizeNext = true;
                continue;
            }
            if (builder.isEmpty()) {
                builder.append(Character.toLowerCase(current));
            } else if (capitalizeNext) {
                builder.append(Character.toUpperCase(current));
                capitalizeNext = false;
            } else {
                builder.append(current);
            }
        }
        return builder.toString();
    }

    private record ResolvedRole(UUID id, String name) {
    }

}
