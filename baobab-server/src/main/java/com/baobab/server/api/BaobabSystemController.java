package com.baobab.server.api;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.server.api.dto.BaobabAppSummaryResponse;
import com.baobab.server.api.mapper.BaobabAppSummaryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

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

    private final BaobabAppRegistry appRegistry;
    private final BResourceRegistry resourceRegistry;
    private final BaobabAppSummaryMapper appSummaryMapper;

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of(
                "project", "baobab",
                "phase", "bootstrap",
                "mode", "backend-first-v1",
                "loaded_apps", appRegistry.listAll().stream().map(BaobabAppManifest::appId).sorted().toList(),
                "loaded_documents", resourceRegistry.listAll().stream().map(BResourceDefinition::resourceName).sorted().toList(),
                "loaded_doctypes", resourceRegistry.listAll().stream().map(BResourceDefinition::resourceName).sorted().toList()
        );
    }

    @GetMapping("/apps")
    public List<BaobabAppSummaryResponse> apps(
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return appRegistry.listAll().stream()
                .map(appSummaryMapper::toResponse)
                .sorted(Comparator.comparing(BaobabAppSummaryResponse::appId))
                .skip(Math.max(0, offset))
                .limit(Math.max(0, limit))
                .toList();
    }
}
