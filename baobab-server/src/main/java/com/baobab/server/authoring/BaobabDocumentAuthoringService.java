package com.baobab.server.authoring;

import java.util.Map;
import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.generator.BaobabSourceWrites;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FetchFrom;
import com.baobab.core.metadata.FieldDefaults;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.naming.NamingService;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.SqlReservedWords;
import com.baobab.core.schema.BaobabExtractedFieldContract;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.baobab.core.schema.BaobabExtractedSchemaMapper;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import com.baobab.server.config.BaobabWorkspaceLocator;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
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
    private final BaobabDocumentCustomizationService customizations;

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
            BaobabDocumentCustomizationService customizations,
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
        this.customizations = customizations;
        this.runtimeSchemaWorkspace = workspaceLocator.runtimeSchemaRoot(runtimeSchemaWorkspace);
    }

    private BaobabSourceWrites sourceWrites = BaobabSourceWrites.NONE;

    @Autowired(required = false)
    public void setSourceWrites(BaobabSourceWrites sourceWrites) {
        this.sourceWrites = sourceWrites == null ? BaobabSourceWrites.NONE : sourceWrites;
    }

    /** The design as {@link #save} would keep it, or why it is refused. Changes nothing. */
    public BaobabDocumentAuthoringRecord check(String requested, BaobabDocumentAuthoringRequest request) {
        String documentType = BResourceDefinition.nameFor(requested);
        LayoutRules.requireValid(request.vantSchema());
        requireSameName(documentType, request);
        if (resourceRegistry.find(documentType).isEmpty()) {
            LayoutRules.requireUsableName(documentType);
        }
        BaobabDocumentAuthoringRecord record = buildRecord(documentType, request);
        BResourceDefinition definition = extractedSchemaMapper.map(record.extractedSchema());
        assertAuthoringEditable(documentType, definition);
        requireNoCustomPrefix(definition);
        SqlReservedWords.requireUsableColumns(definition);
        FieldDefaults.requireValidDefaults(definition);
        FetchFrom.requireValid(definition, resourceRegistry);
        NamingService.requireValid(definition);
        if (definition.single() && record.extractedSchema().isChildTable()) {
            throw new BaobabValidationException("A child table cannot be a single document.");
        }
        requireNoTableInTableRows(documentType, definition);
        requireFinalRecordsKept(documentType, definition);
        resourceRegistry.otherOwner(documentType, definition.module()).ifPresent(owner -> {
            throw new BaobabValidationException(documentType + " already belongs to the app " + owner
                    + ". Choose another name, or add fields to it with Customize.");
        });
        if (!definition.coreDocument() && (definition.module() == null || definition.module().isBlank())) {
            throw new BaobabValidationException("Choose the app " + documentType + " belongs to.");
        }
        return record;
    }

    /** Turning submit off would make submitted records editable again, so it waits until none is left. */
    private void requireFinalRecordsKept(String documentType, BResourceDefinition definition) {
        if (definition.submittable()) return;
        BResourceDefinition current = resourceRegistry.find(documentType).orElse(null);
        if (current == null || !current.submittable()) return;
        if (baobabDB.anyWithStatus(current, BaobabConstants.DOCSTATUS_SUBMITTED)) {
            throw new BaobabValidationException(current.resourceLabel()
                    + " has submitted records, so it stays a final document. Cancel them first to turn submit off.");
        }
    }

    public BaobabDocumentAuthoringRecord save(String requested, BaobabDocumentAuthoringRequest request) {
        String documentType = BResourceDefinition.nameFor(requested);
        BaobabDocumentAuthoringRecord record = check(documentType, request);
        BResourceDefinition definition = extractedSchemaMapper.map(record.extractedSchema());
        boolean single = definition.single() && !definition.virtualDocument() && definition.persistenceAdapter() == null;
        if (single && resourceRegistry.find(documentType).filter(existing -> !existing.single()).isPresent()) {
            baobabDB.adoptSingleRecord(definition);   // refuses before anything changes when there are several records
        }
        // Files, registry and database cannot share one transaction, so a save runs in two stages. Until the table is
        // changed, a failure puts the previous files and definition back. Once it is changed, the record is stored
        // first, so what is stored always matches the table, and a later failure says that saving again finishes it.
        Optional<BResourceDefinition> previous = resourceRegistry.find(documentType);
        Optional<BaobabDocumentAuthoringRecord> previousRecord = store.find(documentType);
        BResourceDefinition effective;
        try {
            // The app's own files and classes describe only its own fields; other apps' custom fields join at runtime.
            persistBlueprintIfPossible(definition, record);
            effective = effectiveDefinition(record);
            resourceRegistry.register(effective);
            syncRuntimeSchema(effective);
        } catch (RuntimeException failure) {
            undo(documentType, definition, previous, previousRecord);
            throw failure instanceof BaobabValidationException ? failure : new BaobabPersistenceException("Saving " + documentType
                    + " failed before its table changed, and its previous definition was put back: " + failure.getMessage(), failure);
        }
        BaobabDocumentAuthoringRecord saved = store.save(record);
        try {
            if (single) {
                baobabDB.adoptSingleRecord(effective);
            }
            scaffoldAppSources(definition);
            securityBootstrapper.ensureDeveloperPermissions(effective);
        } catch (BaobabValidationException refused) {
            throw refused;
        } catch (RuntimeException failure) {
            throw new BaobabPersistenceException(documentType + " was saved and its table updated, but finishing failed: "
                    + failure.getMessage() + ". Save it again to finish.", failure);
        }
        return saved;
    }

    /** Puts back the definition and app files a failed save replaced, or removes those of a new document type. */
    private void undo(String documentType, BResourceDefinition attempted, Optional<BResourceDefinition> previous,
                      Optional<BaobabDocumentAuthoringRecord> previousRecord) {
        try {
            if (previous.isPresent()) {
                resourceRegistry.register(previous.get());
            } else {
                resourceRegistry.unregister(documentType);
            }
            if (previousRecord.isPresent()) {
                blueprintWriter.writeBlueprint(extractedSchemaMapper.map(previousRecord.get().extractedSchema()), previousRecord.get());
            } else if (previous.isEmpty()) {
                blueprintWriter.deleteBlueprint(attempted);
            }
        } catch (RuntimeException alsoFailed) {
            log.warn("Could not fully put back {} after a failed save: {}", documentType, alsoFailed.getMessage());
        }
    }

    public BaobabDocumentAuthoringRecord seedBundled(String documentType, BaobabDocumentAuthoringRequest request) {
        BaobabDocumentAuthoringRecord record = buildRecord(documentType, request);
        resourceRegistry.register(effectiveDefinition(record));
        return store.save(record);
    }

    /** Re-registers the document with its current customizations and adds or retires their columns. */
    public BResourceDefinition applyCustomizations(String documentType) {
        BaobabDocumentAuthoringRecord record = store.find(documentType)
                .orElseThrow(() -> new BaobabValidationException("Unknown document: " + documentType));
        BResourceDefinition effective = effectiveDefinition(record);
        SqlReservedWords.requireUsableColumns(effective);
        FieldDefaults.requireValidDefaults(effective);
        FetchFrom.requireValid(effective, resourceRegistry);
        resourceRegistry.register(effective);
        syncRuntimeSchema(effective);
        securityBootstrapper.ensureDeveloperPermissions(effective);
        return effective;
    }

    /** The document's own field names, without other apps' custom fields. */
    public List<String> originalFieldnames(String documentType) {
        return store.find(documentType)
                .map(record -> record.extractedSchema().fields().stream()
                        .map(BaobabExtractedFieldContract::fieldname)
                        .toList())
                .orElse(List.of());
    }

    /**
     * The authoring record with other apps' custom fields added to its form schema, for server code that needs to
     * know every field. Desk and the design screen use {@link #find(String)} and the customizations themselves.
     */
    public Optional<BaobabDocumentAuthoringRecord> findWithCustomizations(String documentType) {
        return find(documentType).map(record -> new BaobabDocumentAuthoringRecord(
                record.documentType(),
                customizations.withCustomFields(documentType, record.vantSchema()),
                customizations.extend(record.extractedSchema(), record.vantSchema()),
                record.clientScript()));
    }

    private BResourceDefinition effectiveDefinition(BaobabDocumentAuthoringRecord record) {
        return extractedSchemaMapper.map(customizations.extend(record.extractedSchema(), record.vantSchema()));
    }

    private void requireNoCustomPrefix(BResourceDefinition definition) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldname() != null && field.fieldname().startsWith(BaobabConstants.CUSTOM_FIELD_PREFIX)) {
                throw new BaobabValidationException("Field " + field.fieldname() + ": names starting with "
                        + BaobabConstants.CUSTOM_FIELD_PREFIX + " are kept for fields other apps add.");
            }
        }
    }

    /** A document type keeps the name it was created with: its table, class, files and links all carry it. */
    private void requireSameName(String documentType, BaobabDocumentAuthoringRequest request) {
        JsonNode named = request.vantSchema() == null ? null : request.vantSchema().get("name");
        if (named == null || !named.isString() || named.asString().isBlank()) return;
        String design = BResourceDefinition.nameFor(named.asString());
        if (!design.equals(documentType)) {
            throw new BaobabValidationException("A document type cannot be renamed.");
        }
    }

    private BaobabDocumentAuthoringRecord buildRecord(String documentType, BaobabDocumentAuthoringRequest request) {
        JsonNode sanitizedSchema = contractFactory.stripDetachedClientScript(request.vantSchema());
        VantSchemaFields.helpLast(sanitizedSchema); // a form's Help tab is always its last
        if (sanitizedSchema instanceof ObjectNode form) {
            // The form carries the real name; what was typed, such as "Supplier payment", stays as the label.
            String typed = form.path("name").asString("");
            if (!form.hasNonNull("description") && !typed.isBlank() && !typed.equals(documentType)) form.put("description", typed);
            form.put("name", documentType);
        }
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
        if (definition.coreDocument()) {
            generateCoreSources(definition);
            return;
        }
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
        // A document type lives in its app's files. Without them it would last only until the next restart while its
        // table and records stayed behind, so the save is refused before anything changes.
        try {
            blueprintWriter.writeBlueprint(definition, record);
        } catch (BaobabConfigurationException exception) {
            if (!definition.coreDocument() && appResourceLoader.findConfiguredAppModule(definition.module()).isEmpty()) {
                throw new BaobabValidationException("No app installed here owns the module " + definition.module() + ", so "
                        + definition.resourceName() + " would not be kept. Choose the app this document belongs to.");
            }
            throw exception;
        }
    }

    /** A contributor saved one of Baobab's own documents: its classes are written into baobab-core. */
    private void generateCoreSources(BResourceDefinition definition) {
        try {
            generatorService.generateCoreDocument(definition);
        } catch (Exception exception) {
            throw new BaobabConfigurationException("Writing the classes of " + definition.resourceName() + " failed: " + exception.getMessage(), exception);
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
        // A form's Help tab is shown last, also for a form an app wrote by hand with Help elsewhere.
        return store.find(documentType).map(record -> {
            if (!VantSchemaFields.helpOutOfPlace(record.vantSchema())) return record;
            JsonNode copy = record.vantSchema().deepCopy();
            VantSchemaFields.helpLast(copy);
            return new BaobabDocumentAuthoringRecord(record.documentType(), copy, record.extractedSchema(), record.clientScript());
        });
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
        // A packaged app changes only by a new release; developers customize its documents instead.
        if (!definition.coreDocument() && !runtimeModeGuard.allowsCoreDocumentAuthoring()
                && appResourceLoader.isPackagedApp(definition.module())) {
            throw new BaobabPermissionDeniedException("Document " + documentType
                    + " belongs to an app installed as a package. Customize it, or design it in the app's source.");
        }
        resourceRegistry.find(documentType)
                .filter(BResourceDefinition::coreDocument)
                .ifPresent(existing -> {
                    runtimeModeGuard.requireCoreDocumentAuthoringAllowed();
                });
    }

    /**
     * Table rows cannot hold a table yet: rows are stored one level deep, so a table inside a row would not be kept.
     * Refused both ways: a table field whose rows have a table, and a table field on a type used as another's rows.
     */
    private void requireNoTableInTableRows(String documentType, BResourceDefinition definition) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldtype() != BFieldType.TABLE || field.options() == null || field.options().isBlank()) continue;
            String rowType = field.options().trim();
            // The row type is named exactly: padding or another case would leave a table no save can find.
            boolean misspelt = !rowType.equals(field.options()) || (resourceRegistry.find(rowType).isEmpty()
                    && resourceRegistry.listAll().stream().anyMatch(other -> other.resourceName().equalsIgnoreCase(rowType)));
            if (misspelt) throw new BaobabValidationException("The table " + field.label() + " must name its row type exactly, as \""
                    + resourceRegistry.listAll().stream().map(BResourceDefinition::resourceName).filter(name -> name.equalsIgnoreCase(rowType))
                    .findFirst().orElse(rowType) + "\".");
            boolean rowsHaveTable = rowType.equals(documentType) || resourceRegistry.find(rowType).map(rows -> rows.fields().stream()
                    .anyMatch(column -> column.fieldtype() == BFieldType.TABLE)).orElse(false);
            if (rowsHaveTable) throw new BaobabValidationException("The table " + field.label() + " uses " + rowType
                    + " for its rows, which has a table of its own. A table inside table rows is not supported yet.");
        }
        if (definition.fields().stream().noneMatch(field -> field.fieldtype() == BFieldType.TABLE)) return;
        resourceRegistry.listAll().stream()
                .filter(other -> !other.resourceName().equals(documentType))
                .filter(other -> other.fields().stream().anyMatch(field -> field.fieldtype() == BFieldType.TABLE
                        && field.options() != null && documentType.equals(field.options().trim())))
                .findFirst()
                .ifPresent(parent -> {
                    throw new BaobabValidationException(documentType + " is used for the rows of a table in " + parent.resourceName()
                            + ", so it cannot have a table of its own. A table inside table rows is not supported yet.");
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
