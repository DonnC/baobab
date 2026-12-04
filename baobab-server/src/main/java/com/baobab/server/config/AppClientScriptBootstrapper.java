package com.baobab.server.config;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.authoring.BaobabClientScriptDefinition;
import com.baobab.server.authoring.BaobabClientScriptService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gives a document the form script its app ships in {@code src/main/resources/baobab/client-scripts/<Document>.js},
 * when the document has no script yet. Like app web pages these are starting points: once a script exists,
 * edits made in Desk are kept on every start and upgrade.
 */
@Component
@Order(265)
@Slf4j
public class AppClientScriptBootstrapper implements ApplicationRunner {

    private static final String CLIENT_SCRIPT_PATTERN = "classpath*:/baobab/client-scripts/*.js";

    private final WorkspaceAppResourceLoader appResourceLoader;
    private final BaobabSecurityBootstrapper securityBootstrapper;
    private final BResourceRegistry resourceRegistry;
    private final BaobabClientScriptService clientScripts;

    public AppClientScriptBootstrapper(
            WorkspaceAppResourceLoader appResourceLoader,
            BaobabSecurityBootstrapper securityBootstrapper,
            BResourceRegistry resourceRegistry,
            BaobabClientScriptService clientScripts) {
        this.appResourceLoader = appResourceLoader;
        this.securityBootstrapper = securityBootstrapper;
        this.resourceRegistry = resourceRegistry;
        this.clientScripts = clientScripts;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<WorkspaceAppResourceLoader.AppClientScript> scripts = scripts();
        for (String tenantId : securityBootstrapper.seededTenants()) {
            TenantContext.runAs(new TenantExecution(
                    tenantId,
                    BaobabSecurityService.ADMIN_EMAIL,
                    Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER),
                    true), () -> scripts.forEach(script -> ensure(script, tenantId)));
        }
    }

    private void ensure(WorkspaceAppResourceLoader.AppClientScript script, String tenantId) {
        String documentType = script.documentType();
        if (resourceRegistry.find(documentType).isEmpty()) {
            log.warn("Skipped form script {} of app {}: there is no document {}", script.fileName(), script.appId(), documentType);
            return;
        }
        if (clientScripts.find(documentType).isPresent()) {
            return;
        }
        clientScripts.save(documentType, new BaobabClientScriptDefinition(script.script(), true, null, Map.of()));
        log.info("App {} form script for {} added in tenant {}", script.appId(), documentType, tenantId);
    }

    /** Scripts on the classpath (apps built into the server), then installed app folders; the folder wins. */
    private List<WorkspaceAppResourceLoader.AppClientScript> scripts() {
        Map<String, WorkspaceAppResourceLoader.AppClientScript> byFile = new LinkedHashMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(CLIENT_SCRIPT_PATTERN)) {
                String fileName = resource.getFilename() == null ? "" : resource.getFilename();
                byFile.put(fileName, new WorkspaceAppResourceLoader.AppClientScript(
                        "classpath", fileName, new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8)));
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to read app form scripts", exception);
        }
        for (WorkspaceAppResourceLoader.AppClientScript script : appResourceLoader.loadInstalledAppClientScripts()) {
            byFile.put(script.fileName(), script);
        }
        return new ArrayList<>(byFile.values());
    }
}
