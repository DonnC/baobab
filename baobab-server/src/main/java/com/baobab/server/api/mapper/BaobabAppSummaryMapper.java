package com.baobab.server.api.mapper;

import com.baobab.core.module.BaobabAppManifest;
import com.baobab.server.api.dto.BaobabAppSummaryResponse;
import org.springframework.stereotype.Component;

/**
 * Maps internal app manifests to stable API-facing summaries.
 */
@Component
public class BaobabAppSummaryMapper {

    /**
     * Only installed, enabled apps are registered; install state lives in .baobab/installed-apps.json,
     * not in the app's own (version-controlled) manifest.
     */
    public BaobabAppSummaryResponse toResponse(BaobabAppManifest manifest) {
        return BaobabAppSummaryResponse.builder()
                .appId(manifest.appId())
                .appName(manifest.appName())
                .appLabel(manifest.appLabel())
                .version(manifest.version())
                .enabled(true)
                .installed(true)
                .build();
    }
}
