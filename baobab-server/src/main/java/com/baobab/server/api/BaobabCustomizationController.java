package com.baobab.server.api;

import com.baobab.core.utils.BaobabConstants;

import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.cache.CacheScope;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.server.authoring.BaobabDocumentAuthoringRecord;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import com.baobab.server.authoring.BaobabDocumentCustomizationService;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

/**
 * Lets a developer add fields to a document another app (or Baobab) owns, as the customization of an app whose
 * source is in this workspace. The original form is never changed.
 */
@RestController
@RequestMapping("/api/core/document")
public class BaobabCustomizationController {

    private static final List<String> CACHE_REGIONS = List.of(BaobabConstants.CacheRegions.METADATA_SCHEMA, BaobabConstants.CacheRegions.METADATA_AUTHORING);

    private final BResourceRegistry resourceRegistry;
    private final BaobabDocumentAuthoringService authoringService;
    private final BaobabDocumentCustomizationService customizationService;
    private final WorkspaceAppResourceLoader appResourceLoader;
    private final BaobabRuntimeModeGuard runtimeModeGuard;
    private final BaobabCacheManager cacheManager;

    public BaobabCustomizationController(
            BResourceRegistry resourceRegistry,
            BaobabDocumentAuthoringService authoringService,
            BaobabDocumentCustomizationService customizationService,
            WorkspaceAppResourceLoader appResourceLoader,
            BaobabRuntimeModeGuard runtimeModeGuard,
            BaobabCacheManager cacheManager) {
        this.resourceRegistry = resourceRegistry;
        this.authoringService = authoringService;
        this.customizationService = customizationService;
        this.appResourceLoader = appResourceLoader;
        this.runtimeModeGuard = runtimeModeGuard;
        this.cacheManager = cacheManager;
    }

    /**
     * An app that can appear on the customize screen; {@code editable} when its source is in this workspace.
     * {@code field_prefix} is how its field names must start, so clients need not repeat the naming rule.
     */
    public record CustomizingApp(
            @JsonProperty("app_id") String appId,
            @JsonProperty("label") String label,
            @JsonProperty("editable") boolean editable,
            @JsonProperty("field_prefix") String fieldPrefix) {
    }

    /** The original form, every app's customization in the order they apply, and the apps that may customize it. */
    public record CustomizationView(
            @JsonProperty("document_type") String documentType,
            @JsonProperty("vant_schema") JsonNode vantSchema,
            @JsonProperty("customizations") List<JsonNode> customizations,
            @JsonProperty("apps") List<CustomizingApp> apps) {
    }

    @GetMapping("/{documentType}/customizations")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<CustomizationView> get(@PathVariable String documentType) {
        BResourceDefinition definition = requireDefinition(documentType);
        BaobabDocumentAuthoringRecord record = authoringService.find(documentType)
                .orElseThrow(() -> new BaobabNotFoundException("Document", documentType));
        Optional<String> owningApp = appResourceLoader.findConfiguredAppModule(definition.module())
                .map(module -> module.manifest().appId());
        boolean builder = runtimeModeGuard.mode().allowsAuthoringMutation();
        List<CustomizingApp> apps = appResourceLoader.installedAppModules().stream()
                .map(WorkspaceAppResourceLoader.InstalledAppModule::manifest)
                .filter(manifest -> owningApp.filter(manifest.appId()::equals).isEmpty())
                .map(manifest -> new CustomizingApp(manifest.appId(), manifest.appLabel(),
                        builder && appResourceLoader.customizationSourceDirectory(manifest.appId()).isPresent(),
                        BaobabConstants.Customization.fieldPrefix(manifest.appId())))
                .toList();
        return ResponseEntity.ok(new CustomizationView(documentType, record.vantSchema(),
                customizationService.vantCustomizations(documentType), apps));
    }

    @PutMapping("/{documentType}/customizations/{appId}")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<JsonNode> save(
            @PathVariable String documentType,
            @PathVariable String appId,
            @RequestBody JsonNode customization) {
        runtimeModeGuard.requireAuthoringMutationAllowed();
        requireDefinition(documentType);
        JsonNode saved = customizationService.save(documentType, appId, customization,
                authoringService.originalFieldnames(documentType));
        authoringService.applyCustomizations(documentType);
        CACHE_REGIONS.forEach(region -> cacheManager.region(region, CacheScope.GLOBAL).evict(documentType));
        cacheManager.region(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME, CacheScope.TENANT).evictEverywhere(documentType);
        return ResponseEntity.ok(saved);
    }

    private BResourceDefinition requireDefinition(String documentType) {
        return resourceRegistry.find(documentType)
                .orElseThrow(() -> new BaobabNotFoundException("Document", documentType));
    }
}
