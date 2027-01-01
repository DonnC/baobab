package com.baobab.server.config;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.authoring.BaobabClientScriptDefinition;
import com.baobab.server.authoring.BaobabClientScriptService;
import com.baobab.server.workflow.ClientScriptApproval;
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
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Set;

/**
 * Gives a document the form script its app ships in {@code src/main/resources/baobab/client-scripts/<Document>.js};
 * the file name names the document. The script remembers a fingerprint of the version the app shipped. When a later
 * app version ships a different script, a copy nobody changed is updated to it; a copy edited in Desk is kept, and
 * the server logs that a newer version exists. A script written in Desk without an app is never touched.
 */
@Component
@Order(265)
@Slf4j
public class AppClientScriptBootstrapper implements ApplicationRunner {

    private static final String CLIENT_SCRIPT_PATTERN = "classpath*:/baobab/client-scripts/*.js";
    static final String SHIPPED_BY = "shipped_by_app";
    static final String SHIPPED_FINGERPRINT = "shipped_sha256";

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
        String shipped = fingerprint(script.script());
        Optional<BaobabClientScriptDefinition> current = clientScripts.find(documentType);
        if (current.isEmpty()) {
            ClientScriptApproval.approving(() -> clientScripts.save(documentType, shippedDefinition(script, shipped, true)));
            log.info("App {} form script for {} added in tenant {}", script.appId(), documentType, tenantId);
            return;
        }
        Object lastShipped = current.get().metadata() == null ? null : current.get().metadata().get(SHIPPED_FINGERPRINT);
        if (lastShipped == null || shipped.equals(lastShipped)) {
            return; // Written in Desk, or already the app's current version.
        }
        if (unchanged(current.get().script(), lastShipped)) {
            ClientScriptApproval.approving(() -> clientScripts.save(documentType, shippedDefinition(script, shipped, current.get().enabled())));
            log.info("App {} form script for {} updated to the app's new version in tenant {}", script.appId(), documentType, tenantId);
        } else {
            log.info("App {} ships a new form script for {}, but tenant {} edited its copy in Desk; the edited one is kept",
                    script.appId(), documentType, tenantId);
        }
    }

    /** The script as the app ships it, remembering which version that was so a later one can tell if it was edited. */
    private BaobabClientScriptDefinition shippedDefinition(WorkspaceAppResourceLoader.AppClientScript script, String shipped,
                                                          Boolean enabled) {
        return new BaobabClientScriptDefinition(script.script(), enabled, shipped.substring(0, 12),
                Map.of(SHIPPED_BY, script.appId(), SHIPPED_FINGERPRINT, shipped));
    }

    /** Saving trims a script, so a copy nobody edited is the shipped file without its trailing line break. */
    static boolean unchanged(String stored, Object lastShipped) {
        String script = stored == null ? "" : stored;
        return fingerprint(script).equals(lastShipped) || fingerprint(script + "\n").equals(lastShipped);
    }

    public static String fingerprint(String script) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    (script == null ? "" : script.replace("\r\n", "\n")).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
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
