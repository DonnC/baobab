package com.baobab.server.api.mapper;

import com.baobab.core.module.BaobabAppManifest;
import com.baobab.server.api.dto.BaobabAppSummaryResponse;
import org.springframework.stereotype.Component;

/**
 * Maps internal app manifests to stable API-facing summaries.
 */
@Component
public class BaobabAppSummaryMapper {

    public BaobabAppSummaryResponse toResponse(BaobabAppManifest manifest) {
        return BaobabAppSummaryResponse.builder()
                .appId(manifest.appId())
                .appName(manifest.appName())
                .appLabel(manifest.appLabel())
                .version(manifest.version())
                .enabled(manifest.enabled())
                .installed(manifest.installed())
                .build();
    }
}
