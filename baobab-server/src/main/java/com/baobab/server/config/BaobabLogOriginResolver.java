package com.baobab.server.config;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.utils.BaobabConstants;

import java.util.List;
import java.util.Locale;

public class BaobabLogOriginResolver {

    private static final List<String> DOCUMENT_PREFIXES = List.of(
            "/api/document/",
            "/api/core/document/",
            "/api/core/doctype/");

    private final BResourceRegistry resourceRegistry;
    private final BaobabAppRegistry appRegistry;

    public BaobabLogOriginResolver(BResourceRegistry resourceRegistry, BaobabAppRegistry appRegistry) {
        this.resourceRegistry = resourceRegistry;
        this.appRegistry = appRegistry;
    }

    public String resolve(String requestPath) {
        if (requestPath == null || requestPath.isBlank()) {
            return BaobabConstants.Logging.ORIGIN_SERVER;
        }

        String path = requestPath.trim();
        String documentType = extractDocumentType(path);
        if (documentType != null) {
            return resolveFromDocumentType(documentType);
        }

        if (path.startsWith("/api/core/")) {
            return BaobabConstants.Logging.ORIGIN_CORE;
        }

        String moduleCandidate = firstPathSegment(path);
        if (moduleCandidate == null) {
            return BaobabConstants.Logging.ORIGIN_SERVER;
        }

        return appRegistry.listAll().stream()
                .filter(manifest -> matchesModuleKey(manifest, moduleCandidate))
                .map(BaobabAppManifest::appName)
                .findFirst()
                .orElse(BaobabConstants.Logging.ORIGIN_SERVER);
    }

    private String resolveFromDocumentType(String documentType) {
        return resourceRegistry.find(documentType)
                .map(this::resolveFromDefinition)
                .orElse(BaobabConstants.Logging.ORIGIN_SERVER);
    }

    private String resolveFromDefinition(BResourceDefinition definition) {
        if (definition.coreDocument()) {
            return BaobabConstants.Logging.ORIGIN_CORE;
        }
        return appRegistry.listAll().stream()
                .filter(manifest -> matchesModuleKey(manifest, definition.module()))
                .map(BaobabAppManifest::appName)
                .findFirst()
                .orElse(definition.module());
    }

    private String extractDocumentType(String path) {
        for (String prefix : DOCUMENT_PREFIXES) {
            if (!path.startsWith(prefix)) {
                continue;
            }
            String remaining = path.substring(prefix.length());
            int slashIndex = remaining.indexOf('/');
            return slashIndex >= 0 ? remaining.substring(0, slashIndex) : remaining;
        }
        return null;
    }

    private String firstPathSegment(String path) {
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        if (normalized.isBlank()) {
            return null;
        }
        int slashIndex = normalized.indexOf('/');
        String segment = slashIndex >= 0 ? normalized.substring(0, slashIndex) : normalized;
        return segment.toLowerCase(Locale.ROOT);
    }

    private boolean matchesModuleKey(BaobabAppManifest manifest, String moduleKey) {
        if (moduleKey == null || moduleKey.isBlank()) {
            return false;
        }
        String candidate = moduleKey.toLowerCase(Locale.ROOT);
        return manifest.appId().equalsIgnoreCase(candidate)
                || manifest.appName().equalsIgnoreCase(candidate)
                || manifest.artifactId().equalsIgnoreCase(candidate);
    }
}
