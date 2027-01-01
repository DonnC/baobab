package com.baobab.server.api;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.security.BaobabSecurityPosture;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.api.dto.BaobabAppSummaryResponse;
import com.baobab.server.api.mapper.BaobabAppSummaryMapper;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import com.baobab.server.security.SecurityPosture;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Exposes operational bootstrap state for the Baobab runtime host.
 *
 * <p>The endpoints in this controller are intentionally narrow and framework
 * oriented. They help verify that the modular monolith has loaded its app
 * manifests and resource metadata before more advanced runtime behavior such as
 * CRUD execution is introduced.</p>
 */
@RestController
@RequestMapping("/api/system")
@RequiredArgsConstructor
public class BaobabSystemController {
    /** The running framework version, from the server jar; "development" when run from source. */
    static final String VERSION = Objects.requireNonNullElse(BaobabSystemController.class.getPackage().getImplementationVersion(), "development");

    private final BaobabAppRegistry appRegistry;
    private final BResourceRegistry resourceRegistry;
    private final BaobabAppSummaryMapper appSummaryMapper;
    private final BaobabRuntimeModeGuard runtimeModeGuard;
    private final BaobabSecurityService securityService;
    private final SecurityPosture securityPosture;

    /** How the workspace is protected, without secret values; System Managers of the main workspace. */
    @GetMapping("/security/posture")
    public BaobabSecurityPosture securityPosture() {
        return securityPosture.read();
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        BaobabSecuritySnapshot snapshot = securityService.currentSnapshot();
        List<String> visibleApps = securityService.visibleApps();
        List<String> visibleDocuments = securityService.visibleDocuments();
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("project", "baobab");
        status.put("version", VERSION);
        status.put("phase", "bootstrap");
        status.put("mode", runtimeModeGuard.mode().wireValue());
        status.put("capabilities", Map.of(
                BaobabConstants.RuntimeMode.CAPABILITY_AUTHORING_MUTATION,
                runtimeModeGuard.mode().allowsAuthoringMutation(),
                "core_document_authoring",
                runtimeModeGuard.allowsCoreDocumentAuthoring()));
        status.put("loaded_apps", visibleApps);
        status.put("loaded_documents", visibleDocuments);
        status.put("loaded_document_types", visibleDocuments);
        status.put("security", Map.of(
                "current_user", snapshot.currentUser(),
                "modules", snapshot.modules(),
                "documents", snapshot.documents()));
        return status;
    }

    @GetMapping("/apps")
    public List<BaobabAppSummaryResponse> apps(
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return appRegistry.listAll().stream()
                .filter(app -> securityService.hasModuleAccess(app.appId()))
                .map(appSummaryMapper::toResponse)
                .sorted(Comparator.comparing(BaobabAppSummaryResponse::appId))
                .skip(Math.max(0, offset))
                .limit(Math.max(0, limit))
                .toList();
    }
}
