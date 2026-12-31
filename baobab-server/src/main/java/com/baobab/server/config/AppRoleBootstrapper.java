package com.baobab.server.config;

import tools.jackson.core.JacksonException;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabDocumentPermission;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.service.DocumentService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Creates the roles installed apps ship in {@code src/main/resources/baobab/roles/*.role.json}:
 *
 * <pre>{@code
 * {
 *   "role_name": "Stock Approver",
 *   "description": "Approves voids and transfers",
 *   "permissions": [
 *     { "module": "stock" },
 *     { "document": "StockVoid", "read": true, "actions": ["approve", "reject"] }
 *   ]
 * }
 * }</pre>
 *
 * Only what is missing is added, so administrators own a role once it exists: their changes in Desk are kept
 * on every start and upgrade. A grant naming an unknown document is skipped with a warning.
 */
@Component
@Order(230)
@Slf4j
public class AppRoleBootstrapper implements ApplicationRunner {

    private static final String ROLE_RESOURCE_PATTERN = "classpath*:/baobab/roles/*.role.json";

    private final WorkspaceAppResourceLoader appResourceLoader;
    private final BaobabSecurityBootstrapper securityBootstrapper;
    private final BResourceRegistry resourceRegistry;
    private final DocumentService<BaobabDocument> documentService;
    private final ObjectMapper objectMapper;

    public AppRoleBootstrapper(
            WorkspaceAppResourceLoader appResourceLoader,
            BaobabSecurityBootstrapper securityBootstrapper,
            BResourceRegistry resourceRegistry,
            DocumentService<BaobabDocument> documentService,
            ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.appResourceLoader = appResourceLoader;
        this.securityBootstrapper = securityBootstrapper;
        this.resourceRegistry = resourceRegistry;
        this.documentService = documentService;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (WorkspaceAppResourceLoader.AppRoleFile file : roleFiles()) {
            String roleName = file.role().path("role_name").asString("").trim();
            if (roleName.isEmpty()) {
                log.warn("Skipped role file {} of app {}: it has no role_name", file.fileName(), file.appId());
                continue;
            }
            List<BaobabSecurityBootstrapper.RoleGrant> grants = grants(file, roleName);
            String description = file.role().path("description").asString("");
            for (String tenantId : securityBootstrapper.seededTenants()) {
                int added = securityBootstrapper.ensureRole(tenantId, roleName, description, grants);
                if (added > 0) {
                    log.info("App {} role '{}': added {} rule(s) in tenant {}", file.appId(), roleName, added, tenantId);
                }
            }
        }
    }

    /** Role files on the classpath (apps built into the server), then installed app folders; the folder wins. */
    private List<WorkspaceAppResourceLoader.AppRoleFile> roleFiles() {
        Map<String, WorkspaceAppResourceLoader.AppRoleFile> byName = new LinkedHashMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(ROLE_RESOURCE_PATTERN)) {
                String fileName = resource.getFilename() == null ? "" : resource.getFilename();
                byName.put(fileName, new WorkspaceAppResourceLoader.AppRoleFile(
                        "classpath", fileName, objectMapper.readTree(resource.getInputStream())));
            }
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to read app role files", exception);
        }
        for (WorkspaceAppResourceLoader.AppRoleFile file : appResourceLoader.loadInstalledAppRoles()) {
            byName.put(file.fileName(), file);
        }
        return new ArrayList<>(byName.values());
    }

    List<BaobabSecurityBootstrapper.RoleGrant> grants(WorkspaceAppResourceLoader.AppRoleFile file, String roleName) {
        List<BaobabSecurityBootstrapper.RoleGrant> grants = new ArrayList<>();
        for (JsonNode permission : file.role().path("permissions")) {
            String documentType = permission.path("document").asString("").trim();
            String module = permission.path("module").asString("").trim();
            if (documentType.isEmpty()) {
                if (module.isEmpty()) {
                    log.warn("Skipped a grant of role '{}' ({}): name a document or a module", roleName, file.fileName());
                } else {
                    grants.add(new BaobabSecurityBootstrapper.RoleGrant(module, null, false, false, false, false,
                            permission.path("design").asBoolean(false), Set.of()));
                }
                continue;
            }
            Optional<BResourceDefinition> definition = resourceRegistry.find(documentType);
            if (definition.isEmpty()) {
                log.warn("Skipped grant on unknown document {} in role '{}' ({})", documentType, roleName, file.fileName());
                continue;
            }
            Set<String> actions = BaobabDocumentPermission.parseActions(
                    permission.has("actions") ? jsonList(permission.path("actions")) : null);
            warnAboutUndeclaredActions(documentType, actions, roleName, file);
            grants.add(new BaobabSecurityBootstrapper.RoleGrant(
                    module.isEmpty() ? definition.get().module() : module,
                    documentType,
                    permission.path("read").asBoolean(false),
                    permission.path("create").asBoolean(false),
                    permission.path("write").asBoolean(false),
                    permission.path("delete").asBoolean(false),
                    permission.path("design").asBoolean(false),
                    actions));
        }
        return grants;
    }

    private static final Set<String> FRAMEWORK_ACTIONS = Set.of(BaobabRecordAccess.SHARE, BaobabRecordAccess.EXPORT);

    private void warnAboutUndeclaredActions(String documentType, Set<String> actions, String roleName,
            WorkspaceAppResourceLoader.AppRoleFile file) {
        if (actions.isEmpty()) {
            return;
        }
        Set<String> declared = documentService.declaredActions(documentType);
        for (String action : actions) {
            // Share and export are the framework's own actions, on every document, so no app declares them.
            if (!action.equals(BaobabDocumentPermission.ALL_ACTIONS) && !FRAMEWORK_ACTIONS.contains(action) && !declared.contains(action)) {
                log.warn("Role '{}' ({}) grants '{}' on {}, but neither a @BaobabMethod nor @BaobabActions there declares it",
                        roleName, file.fileName(), action, documentType);
            }
        }
    }

    private static List<String> jsonList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(value -> values.add(value.asString("")));
        } else if (!node.isNull() && !node.isMissingNode()) {
            values.add(node.asString(""));
        }
        return values;
    }
}
