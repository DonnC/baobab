package com.baobab.server.authoring;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.baobab.core.schema.BaobabExtractedSchemaMapper;
import com.baobab.server.config.BaobabWorkspaceLocator;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.Optional;

@Service
@Slf4j
public class BaobabDocTypeAuthoringService {

    private final BaobabDocTypeAuthoringStore store;
    private final BResourceRegistry resourceRegistry;
    private final BaobabExtractedSchemaMapper extractedSchemaMapper;
    private final BaobabAuthoringContractFactory contractFactory;
    private final BaobabGeneratorService generatorService;
    private final WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;
    private final WorkspaceAppResourceLoader appResourceLoader;
    private final Path runtimeSchemaWorkspace;

    public BaobabDocTypeAuthoringService(
            BaobabDocTypeAuthoringStore store,
            BResourceRegistry resourceRegistry,
            BaobabExtractedSchemaMapper extractedSchemaMapper,
            BaobabAuthoringContractFactory contractFactory,
            BaobabGeneratorService generatorService,
            WorkspaceBaobabDocumentBlueprintWriter blueprintWriter,
            WorkspaceAppResourceLoader appResourceLoader,
            BaobabWorkspaceLocator workspaceLocator,
            @Value("${baobab.bootstrap.workspace:.baobab/runtime-schema}") String runtimeSchemaWorkspace) {
        this.store = store;
        this.resourceRegistry = resourceRegistry;
        this.extractedSchemaMapper = extractedSchemaMapper;
        this.contractFactory = contractFactory;
        this.generatorService = generatorService;
        this.blueprintWriter = blueprintWriter;
        this.appResourceLoader = appResourceLoader;
        this.runtimeSchemaWorkspace = workspaceLocator.runtimeSchemaRoot(runtimeSchemaWorkspace);
    }

    public BaobabDocTypeAuthoringRecord save(String documentType, BaobabDocTypeAuthoringRequest request) {
        BaobabDocTypeAuthoringRecord record = buildRecord(documentType, request);
        BResourceDefinition definition = extractedSchemaMapper.map(record.extractedSchema());
        blueprintWriter.writeBlueprint(definition, record);
        resourceRegistry.register(definition);
        syncRuntimeSchema(definition);
        scaffoldAppSources(definition);
        return store.save(record);
    }

    public BaobabDocTypeAuthoringRecord seedBundled(String documentType, BaobabDocTypeAuthoringRequest request) {
        BaobabDocTypeAuthoringRecord record = buildRecord(documentType, request);
        resourceRegistry.register(extractedSchemaMapper.map(record.extractedSchema()));
        return store.save(record);
    }

    private BaobabDocTypeAuthoringRecord buildRecord(String documentType, BaobabDocTypeAuthoringRequest request) {
        JsonNode sanitizedSchema = contractFactory.stripDetachedClientScript(request.vantSchema());
        BaobabExtractedSchemaContract normalizedContract = contractFactory.build(
                documentType,
                sanitizedSchema,
                request.extractedSchema());

        BaobabClientScriptDefinition clientScript = request.clientScript();
        if (clientScript == null) {
            String extractedScript = contractFactory.extractInlineClientScript(request.vantSchema());
            if (extractedScript != null) {
                clientScript = new BaobabClientScriptDefinition(extractedScript, true, "1", null);
            }
        }

        return new BaobabDocTypeAuthoringRecord(
                documentType,
                sanitizedSchema,
                normalizedContract,
                clientScript);
    }

    private void syncRuntimeSchema(BResourceDefinition definition) {
        log.info("Synchronizing runtime schema for {}", definition.resourceName());
        generatorService.syncSchema(
                definition,
                runtimeSchemaWorkspace.resolve("prepare"),
                BaobabGeneratorService.SchemaSyncOptions.runtimePrepare());
        generatorService.syncSchema(
                definition,
                runtimeSchemaWorkspace.resolve("relations"),
                BaobabGeneratorService.SchemaSyncOptions.runtimeRelations());
    }

    private void scaffoldAppSources(BResourceDefinition definition) {
        appResourceLoader.findConfiguredAppModule(definition.module())
                .map(WorkspaceAppResourceLoader.ConfiguredAppModule::manifest)
                .ifPresentOrElse(
                        manifest -> generateSourceArtifacts(definition, manifest),
                        () -> log.warn(
                                "Skipping source scaffolding for {} because no app manifest was found for module {}",
                                definition.resourceName(),
                                definition.module()));
    }

    private void generateSourceArtifacts(BResourceDefinition definition, BaobabAppManifest manifest) {
        try {
            log.info(
                    "Generating backend source artifacts for {} in app {}",
                    definition.resourceName(),
                    manifest.appName());
            generatorService.generate(definition, manifest.packageName(), manifest.appName());
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Failed to scaffold backend artifacts for " + definition.resourceName(),
                    exception);
        }
    }

    public Optional<BaobabDocTypeAuthoringRecord> find(String documentType) {
        return store.find(documentType);
    }

    public Optional<BaobabClientScriptDefinition> findClientScript(String documentType) {
        return find(documentType).map(BaobabDocTypeAuthoringRecord::clientScript);
    }
}
