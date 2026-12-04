package com.baobab.server.authoring;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.baobab.core.schema.BaobabExtractedSchemaMapper;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import com.baobab.server.config.BaobabWorkspaceLocator;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;
import java.util.Optional;

@Service
@Slf4j
public class BaobabDocumentAuthoringService {

    private final BaobabDocumentAuthoringStore store;
    private final BResourceRegistry resourceRegistry;
    private final BaobabExtractedSchemaMapper extractedSchemaMapper;
    private final BaobabAuthoringContractFactory contractFactory;
    private final BaobabGeneratorService generatorService;
    private final WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;
    private final WorkspaceAppResourceLoader appResourceLoader;
    private final BaobabRuntimeModeGuard runtimeModeGuard;
    private final Path runtimeSchemaWorkspace;
    private final BaobabDB baobabDB;
    private final BaobabSecurityBootstrapper securityBootstrapper;

    public BaobabDocumentAuthoringService(
            BaobabDocumentAuthoringStore store,
            BResourceRegistry resourceRegistry,
            BaobabExtractedSchemaMapper extractedSchemaMapper,
            BaobabAuthoringContractFactory contractFactory,
            BaobabGeneratorService generatorService,
            WorkspaceBaobabDocumentBlueprintWriter blueprintWriter,
            WorkspaceAppResourceLoader appResourceLoader,
            BaobabRuntimeModeGuard runtimeModeGuard,
            BaobabDB baobabDB,
            BaobabWorkspaceLocator workspaceLocator,
            BaobabSecurityBootstrapper securityBootstrapper,
            @Value("${baobab.bootstrap.workspace:.baobab/runtime-schema}") String runtimeSchemaWorkspace) {
        this.store = store;
        this.resourceRegistry = resourceRegistry;
        this.extractedSchemaMapper = extractedSchemaMapper;
        this.contractFactory = contractFactory;
        this.generatorService = generatorService;
        this.blueprintWriter = blueprintWriter;
        this.appResourceLoader = appResourceLoader;
        this.runtimeModeGuard = runtimeModeGuard;
        this.baobabDB = baobabDB;
        this.securityBootstrapper = securityBootstrapper;
        this.runtimeSchemaWorkspace = workspaceLocator.runtimeSchemaRoot(runtimeSchemaWorkspace);
    }

    private com.baobab.core.generator.BaobabSourceWrites sourceWrites = com.baobab.core.generator.BaobabSourceWrites.NONE;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSourceWrites(com.baobab.core.generator.BaobabSourceWrites sourceWrites) {
        this.sourceWrites = sourceWrites == null ? com.baobab.core.generator.BaobabSourceWrites.NONE : sourceWrites;
    }

    public BaobabDocumentAuthoringRecord save(String documentType, BaobabDocumentAuthoringRequest request) {
        BaobabDocumentAuthoringRecord record = buildRecord(documentType, request);
        BResourceDefinition definition = extractedSchemaMapper.map(record.extractedSchema());
        assertAuthoringEditable(documentType, definition);
        com.baobab.core.persistence.SqlReservedWords.requireUsableColumns(definition);
        com.baobab.core.metadata.FieldDefaults.requireValidDefaults(definition);
        persistBlueprintIfPossible(definition, record);
        resourceRegistry.register(definition);
        syncRuntimeSchema(definition);
        scaffoldAppSources(definition);
        securityBootstrapper.ensureDeveloperPermissions(definition);
        return store.save(record);
    }

    public BaobabDocumentAuthoringRecord seedBundled(String documentType, BaobabDocumentAuthoringRequest request) {
        BaobabDocumentAuthoringRecord record = buildRecord(documentType, request);
        resourceRegistry.register(extractedSchemaMapper.map(record.extractedSchema()));
        return store.save(record);
    }

    private BaobabDocumentAuthoringRecord buildRecord(String documentType, BaobabDocumentAuthoringRequest request) {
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

        return new BaobabDocumentAuthoringRecord(
                documentType,
                sanitizedSchema,
                normalizedContract,
                clientScript);
    }

    private void syncRuntimeSchema(BResourceDefinition definition) {
        syncDocumentSchema(definition);
        // A child saved before its parent got no parent columns; add them now the parent names it.
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldtype() == BFieldType.TABLE && field.options() != null && !field.options().isBlank()) {
                resourceRegistry.find(field.options().trim()).ifPresent(this::syncDocumentSchema);
            }
        }
    }

    private void syncDocumentSchema(BResourceDefinition definition) {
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

    private void persistBlueprintIfPossible(BResourceDefinition definition, BaobabDocumentAuthoringRecord record) {
        try {
            blueprintWriter.writeBlueprint(definition, record);
        } catch (BaobabConfigurationException exception) {
            if (!definition.coreDocument()) {
                log.warn(
                        "Skipping blueprint persistence for {} because no installed app module was found for {}",
                        definition.resourceName(),
                        definition.module());
                return;
            }
            throw exception;
        }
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

    public Optional<BaobabDocumentAuthoringRecord> find(String documentType) {
        return store.find(documentType);
    }

    public Optional<BaobabClientScriptDefinition> findClientScript(String documentType) {
        return find(documentType).map(BaobabDocumentAuthoringRecord::clientScript);
    }

    public void delete(String documentType) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        if (definition.coreDocument()) {
            throw new BaobabPermissionDeniedException(
                    "Core document definitions cannot be deleted from the desk workspace.");
        }

        long existingRecords = baobabDB.count(definition, List.of());
        if (existingRecords > 0) {
            throw new BaobabValidationException(
                    "Document " + documentType + " cannot be deleted because it still has " + existingRecords + " record(s).");
        }

        List<String> references = resourceRegistry.listAll().stream()
                .filter(candidate -> !candidate.resourceName().equals(documentType))
                .flatMap(candidate -> candidate.fields().stream()
                        .filter(field -> referencesDocument(field, documentType))
                        .map(field -> candidate.resourceName() + "." + field.fieldname()))
                .sorted()
                .toList();
        if (!references.isEmpty()) {
            throw new BaobabValidationException(
                    "Document " + documentType + " cannot be deleted because it is still referenced by "
                            + String.join(", ", references) + ".");
        }

        cleanupGeneratedArtifacts(definition);
        blueprintWriter.deleteBlueprint(definition);
        store.delete(documentType);
        resourceRegistry.unregister(documentType);
    }

    private void assertAuthoringEditable(String documentType, BResourceDefinition definition) {
        if (definition.coreDocument()) {
            runtimeModeGuard.requireCoreDocumentAuthoringAllowed();
        }
        resourceRegistry.find(documentType)
                .filter(BResourceDefinition::coreDocument)
                .ifPresent(existing -> {
                    runtimeModeGuard.requireCoreDocumentAuthoringAllowed();
                });
    }

    private boolean referencesDocument(BFieldDefinition field, String documentType) {
        if (field.fieldtype() != BFieldType.LINK && field.fieldtype() != BFieldType.TABLE) {
            return false;
        }
        return documentType.equals(field.options());
    }

    private void cleanupGeneratedArtifacts(BResourceDefinition definition) {
        appResourceLoader.findConfiguredAppModule(definition.module()).ifPresent(configured -> {
            String packagePath = configured.manifest().packageName().replace('.', '/');
            Path javaRoot = configured.moduleDir().resolve("src/main/java").resolve(packagePath);
            deleteIfExists(javaRoot.resolve("document").resolve("_" + definition.resourceName() + ".java"));
            deleteIfExists(javaRoot.resolve("document").resolve(definition.resourceName() + ".java"));
            deleteIfExists(javaRoot.resolve("service").resolve(definition.resourceName() + "Service.java"));
        });

        deleteIfExists(runtimeSchemaWorkspace.resolve("prepare").resolve("runtime_prepare_" + definition.resourceName().toLowerCase() + ".xml"));
        deleteIfExists(runtimeSchemaWorkspace.resolve("relations").resolve("runtime_relations_" + definition.resourceName().toLowerCase() + ".xml"));
    }

    private void deleteIfExists(Path path) {
        try {
            Files.deleteIfExists(path);
            sourceWrites.record(path);
        } catch (Exception exception) {
            throw new BaobabConfigurationException("Failed to delete generated artifact " + path, exception);
        }
    }
}
