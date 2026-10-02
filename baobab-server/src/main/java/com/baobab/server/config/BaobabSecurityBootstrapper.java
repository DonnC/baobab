package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        prefix = "baobab.security", name = "seed-demo-users", havingValue = "true")
@Order(225)
@Slf4j
public class BaobabSecurityBootstrapper implements ApplicationRunner {

    private final DocumentService<BaobabDocument> documentService;
    private final BResourceRegistry resourceRegistry;
    private final BaobabAppRegistry appRegistry;

    public BaobabSecurityBootstrapper(
            DocumentService<BaobabDocument> documentService,
            BResourceRegistry resourceRegistry,
            BaobabAppRegistry appRegistry) {
        this.documentService = documentService;
        this.resourceRegistry = resourceRegistry;
        this.appRegistry = appRegistry;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String tenantId : BaobabSecurityService.COMPATIBILITY_SEED_TENANTS) {
            seedTenantSecurity(tenantId);
        }
    }

    private void seedTenantSecurity(String tenantId) {
        TenantExecution previous = TenantContext.current().orElse(null);
        TenantContext.setCurrent(new TenantExecution(
                tenantId,
                BaobabSecurityService.ADMIN_EMAIL,
                Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER),
                true));
        try {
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
        } finally {
            if (previous != null) {
                TenantContext.setCurrent(previous);
            } else {
                TenantContext.clear();
            }
        }
    }

    private UUID upsertRole(String tenantId, String roleName, String description) {
        Optional<BaobabDocument> existing = documentService.getDocument(BaobabConstants.Resources.ROLE, roleName);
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
        payload.put("first_name", firstName);
        payload.put("last_name", lastName);
        payload.put("display_name", displayName);
        payload.put("enabled", true);
        payload.put("status", "Active");
        payload.put("primary_role", primaryRoleId);
        if (BaobabSecurityService.DEVELOPER_EMAIL.equalsIgnoreCase(email)) {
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

    private void upsertDeveloperPermissions(UUID developerRoleId) {
        for (BaobabAppManifest appManifest : appRegistry.listAll()) {
            upsertRolePermission(
                    developerRoleId,
                    appManifest.appId(),
                    null,
                    true,
                    false,
                    false,
                    false,
                    false,
                    false);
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
        Optional<BaobabDocument> existing = findRolePermission(roleId, module, documentType);
        GenericDocument permission = new GenericDocument();
        permission.setResourceType(BaobabConstants.Resources.ROLE_PERMISSION);
        existing.ifPresent(current -> {
            permission.setId(current.getId());
            permission.setName(current.getName());
        });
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
        documentService.hydrateDocument(BaobabConstants.Resources.ROLE_PERMISSION, permission, payload);
        if (existing.isPresent()) {
            documentService.save(permission);
        } else {
            documentService.insert(BaobabConstants.Resources.ROLE_PERMISSION, permission);
        }
    }

    private Optional<BaobabDocument> findRolePermission(UUID roleId, String module, String documentType) {
        List<FilterCriterion> filters = List.of(new FilterCriterion("role", SqlFilterOperator.EQ, roleId));
        return documentService.getList(BaobabConstants.Resources.ROLE_PERMISSION, filters, 1000, 0).stream()
                .filter(row -> stringValue(row, "module").equals(module == null ? "" : module))
                .filter(row -> stringValue(row, "document_type").equals(documentType == null ? "" : documentType))
                .findFirst();
    }

    private String stringValue(BaobabDocument document, String fieldname) {
        Object value = document.getData().get(fieldname);
        return value == null ? "" : value.toString();
    }
}
