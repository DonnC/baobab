package com.baobab.server.authoring;

import tools.jackson.core.JacksonException;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.generator.BaobabSourceWrites;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.schema.BaobabExtractedFieldContract;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Fields and sections that apps add to documents they do not own.
 *
 * <p>Each app keeps one file per custom field ({@code <fieldname>.json}) and per custom section
 * ({@code <id>.section.json}) under {@code baobab/customizations/<Document>/}. Field names are
 * {@code custom_<app_id>_<field>}. Customizations apply in app install order; Desk places them on the form with
 * vant-flow, and the server adds their fields to the document so they get columns, validation and permissions.
 * A field whose name is taken is skipped and logged; a customization never stops start-up.</p>
 */
@Service
@Slf4j
public class BaobabDocumentCustomizationService {

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]*");
    private static final Set<String> PLACEMENT_KEYS = Set.of("after", "before", "column", "step");
    private static final String FIELD = "field";
    private static final String SECTION = "section";
    private static final String PLACEMENT = "placement";
    private static final String DOCUMENT_TYPE = "document_type";

    private final WorkspaceAppResourceLoader appResourceLoader;
    private final BaobabAuthoringContractFactory contractFactory;
    private final BResourceRegistry resourceRegistry;
    private final ObjectMapper objectMapper;
    private BaobabSourceWrites sourceWrites = BaobabSourceWrites.NONE;
    private volatile Map<String, List<AppCustomization>> byDocument;

    public BaobabDocumentCustomizationService(
            WorkspaceAppResourceLoader appResourceLoader,
            BaobabAuthoringContractFactory contractFactory,
            BResourceRegistry resourceRegistry,
            ObjectMapper objectMapper) {
        this.appResourceLoader = appResourceLoader;
        this.contractFactory = contractFactory;
        this.resourceRegistry = resourceRegistry;
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    public void setSourceWrites(BaobabSourceWrites sourceWrites) {
        this.sourceWrites = sourceWrites == null ? BaobabSourceWrites.NONE : sourceWrites;
    }

    /** One app's additions to one document: entries of {@code {section, placement}} and {@code {field, placement}}. */
    public record AppCustomization(String appId, String label, List<ObjectNode> sections, List<ObjectNode> fields) {
    }

    /** The document's customizations in the order they apply. */
    public List<AppCustomization> forDocument(String documentType) {
        return customizations().getOrDefault(documentType, List.of());
    }

    /** The document's customizations in vant-flow's {@code VfFormCustomization} shape, in the order they apply. */
    public List<JsonNode> vantCustomizations(String documentType) {
        return forDocument(documentType).stream().<JsonNode>map(this::toVant).toList();
    }

    /** Re-reads every app's customization files, for example after one was saved. */
    public void reload() {
        byDocument = null;
    }

    /**
     * The fields the document's customizations add, in the order they apply. A field whose name is already used by
     * the original document or an earlier app is left out.
     */
    public List<JsonNode> customFields(String documentType, Collection<String> originalFieldnames) {
        Set<String> taken = new HashSet<>(originalFieldnames);
        List<JsonNode> fields = new ArrayList<>();
        for (AppCustomization customization : forDocument(documentType)) {
            for (ObjectNode entry : customization.fields()) {
                JsonNode field = entry.path(FIELD);
                String fieldname = field.path("fieldname").asString("");
                if (!taken.add(fieldname)) {
                    log.warn("Skipping custom field {}.{} from app {}: the name is already used",
                            documentType, fieldname, customization.appId());
                    continue;
                }
                fields.add(field);
            }
        }
        return fields;
    }

    /** The original contract with the customizations' fields added, so they get columns like any other field. */
    public BaobabExtractedSchemaContract extend(BaobabExtractedSchemaContract original, JsonNode originalSchema) {
        if (original == null || forDocument(original.documentType()).isEmpty()) {
            return original;
        }
        List<String> originalNames = original.fields().stream().map(BaobabExtractedFieldContract::fieldname).toList();
        List<JsonNode> fields = customFields(original.documentType(), originalNames);
        if (fields.isEmpty()) {
            return original;
        }
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("name", original.documentType());
        schema.set("metadata", originalSchema == null ? objectMapper.createObjectNode() : originalSchema.path("metadata").deepCopy());
        schema.set("sections", objectMapper.createArrayNode().add(sectionOf(fields)));
        List<BaobabExtractedFieldContract> combined = new ArrayList<>(original.fields());
        combined.addAll(contractFactory.build(original.documentType(), schema, null).fields());
        return new BaobabExtractedSchemaContract(original.documentType(), original.resourceLabel(), original.module(),
                original.tableName(), original.tenantScoped(), original.autoname(), original.trackChanges(),
                original.userCannotCreate(), original.virtualDocument(), original.persistenceAdapter(),
                original.isChildTable(), original.single(), original.trackViews(), combined, original.tree());
    }

    /**
     * The original form schema with the custom fields appended in one section, for server code that only needs to
     * know which fields exist and of what type. Desk places them properly with vant-flow.
     */
    public JsonNode withCustomFields(String documentType, JsonNode originalSchema) {
        if (originalSchema == null || !originalSchema.isObject() || forDocument(documentType).isEmpty()) {
            return originalSchema;
        }
        List<JsonNode> fields = customFields(documentType, VantSchemaFields.indexFields(originalSchema).keySet());
        if (fields.isEmpty()) {
            return originalSchema;
        }
        ObjectNode copy = (ObjectNode) originalSchema.deepCopy();
        ArrayNode sections;
        if (copy.path("is_stepper").asBoolean(false) && copy.path("steps").isArray() && !copy.path("steps").isEmpty()) {
            JsonNode lastStep = copy.path("steps").get(copy.path("steps").size() - 1);
            sections = lastStep.path("sections").isArray() ? (ArrayNode) lastStep.path("sections")
                    : ((ObjectNode) lastStep).putArray("sections");
        } else {
            sections = copy.path("sections").isArray() ? (ArrayNode) copy.path("sections") : copy.putArray("sections");
        }
        sections.add(sectionOf(fields));
        return copy;
    }

    /**
     * Replaces {@code appId}'s customization of {@code documentType} with {@code customization} and writes its files.
     * Only an app whose source is in this workspace can be changed, and never the app that owns the document.
     *
     * @return the customization as saved: custom field ids are their names
     */
    public JsonNode save(String documentType, String appId, JsonNode customization, Collection<String> originalFieldnames) {
        BResourceDefinition definition = resourceRegistry.find(documentType)
                .orElseThrow(() -> new BaobabValidationException("Unknown document: " + documentType));
        requireCustomizable(definition, appId);
        Path directory = appResourceLoader.customizationSourceDirectory(appId)
                .orElseThrow(() -> new BaobabPermissionDeniedException("App " + appId
                        + " is not installed from source in this workspace, so its customizations cannot be changed here."))
                .resolve(documentType);
        String owner = customization.path("owner").asString(appId);
        if (!appId.equals(owner)) {
            throw new BaobabValidationException("The customization belongs to " + owner + ", not " + appId + ".");
        }

        Set<String> taken = new HashSet<>(originalFieldnames);
        forDocument(documentType).stream()
                .filter(other -> !other.appId().equals(appId))
                .forEach(other -> other.fields().forEach(entry -> taken.add(entry.path(FIELD).path("fieldname").asString(""))));

        Map<String, ObjectNode> files = new LinkedHashMap<>();
        for (JsonNode entry : customization.path("sections")) {
            ObjectNode section = validSection(appId, entry.path(SECTION));
            files.put(section.path("id").asString("") + BaobabConstants.Customization.SECTION_SUFFIX,
                    fileOf(documentType, SECTION, section, entry.path(PLACEMENT)));
        }
        for (JsonNode entry : customization.path("fields")) {
            ObjectNode field = validField(appId, entry.path(FIELD));
            String fieldname = field.path("fieldname").asString("");
            if (!taken.add(fieldname)) {
                throw new BaobabValidationException("Field " + fieldname + " already exists on " + documentType + ".");
            }
            requireNoTableInTableRows(documentType, field);
            files.put(fieldname + ".json", fileOf(documentType, FIELD, field, entry.path(PLACEMENT)));
        }

        writeFiles(directory, files);
        reload();
        return forDocument(documentType).stream()
                .filter(saved -> saved.appId().equals(appId))
                .findFirst()
                .map(this::toVant)
                .orElseGet(() -> {
                    ObjectNode empty = objectMapper.createObjectNode().put("owner", appId);
                    empty.putArray("fields");
                    return empty;
                });
    }

    /** Table rows are stored one level deep, so a customization cannot put a table inside table rows. */
    private void requireNoTableInTableRows(String documentType, ObjectNode field) {
        if (!com.baobab.core.schema.BaobabExtractedSchemaMapper.isTableType(field.path("fieldtype").asString(""))) return;
        String label = field.path("label").asString(field.path("fieldname").asString(""));
        String raw = field.path("options").asString("");
        String named = raw.trim();
        // A table names its row type exactly; any other spelling would leave a field every save then fails on.
        if (!named.isEmpty() && (resourceRegistry.find(named).isEmpty() || !named.equals(raw))) {
            throw new BaobabValidationException("The table " + label + " names " + named + " for its rows, which is not a document type here.");
        }
        if (resourceRegistry.isTableRows(documentType)) {
            throw new BaobabValidationException(documentType + " is used for the rows of a table, so the table " + label
                    + " cannot be added to it. A table inside table rows is not supported yet.");
        }
        String rowType = field.path("options").asString("").trim();
        boolean rowsHaveTable = rowType.equals(documentType) || resourceRegistry.find(rowType)
                .map(rows -> rows.fields().stream().anyMatch(column -> column.fieldtype() == com.baobab.core.metadata.BFieldType.TABLE))
                .orElse(false);
        if (rowsHaveTable) {
            throw new BaobabValidationException("The table " + label + " uses " + rowType
                    + " for its rows, which has a table of its own. A table inside table rows is not supported yet.");
        }
    }

    /** Refuses documents that cannot be customized by {@code appId}. */
    public void requireCustomizable(BResourceDefinition definition, String appId) {
        if (BaobabConstants.Resources.SERVER_MANAGED.contains(definition.resourceName())) {
            throw new BaobabPermissionDeniedException(definition.resourceName() + " records are written by Baobab and cannot be customized.");
        }
        Optional<String> owningApp = appResourceLoader.findConfiguredAppModule(definition.module())
                .map(module -> module.manifest().appId());
        if (owningApp.filter(appId::equals).isPresent()) {
            throw new BaobabValidationException(definition.resourceName() + " belongs to app " + appId + "; design it instead of customizing it.");
        }
    }

    // ── Reading ─────────────────────────────────────────────

    private Map<String, List<AppCustomization>> customizations() {
        Map<String, List<AppCustomization>> loaded = byDocument;
        if (loaded == null) {
            loaded = load();
            byDocument = loaded;
        }
        return loaded;
    }

    private Map<String, List<AppCustomization>> load() {
        Map<String, Map<String, AppCustomization>> grouped = new LinkedHashMap<>();
        for (WorkspaceAppResourceLoader.AppCustomizationFile file : appResourceLoader.loadInstalledAppCustomizations()) {
            try {
                if (BaobabConstants.Resources.SERVER_MANAGED.contains(file.documentType())) {
                    throw new BaobabValidationException(file.documentType() + " cannot be customized");
                }
                AppCustomization customization = grouped
                        .computeIfAbsent(file.documentType(), ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(file.appId(), appId -> new AppCustomization(appId, file.appLabel(), new ArrayList<>(), new ArrayList<>()));
                JsonNode content = file.content();
                if (file.fileName().endsWith(BaobabConstants.Customization.SECTION_SUFFIX)) {
                    customization.sections().add(entryOf(SECTION, validSection(file.appId(), content.path(SECTION)), content.path(PLACEMENT)));
                } else {
                    customization.fields().add(entryOf(FIELD, validField(file.appId(), content.path(FIELD)), content.path(PLACEMENT)));
                }
            } catch (RuntimeException exception) {
                log.warn("Skipping customization {}/{} from app {}: {}", file.documentType(), file.fileName(),
                        file.appId(), exception.getMessage());
            }
        }
        Map<String, List<AppCustomization>> result = new LinkedHashMap<>();
        grouped.forEach((documentType, byApp) -> result.put(documentType, List.copyOf(byApp.values())));
        return result;
    }

    private ObjectNode toVant(AppCustomization customization) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("owner", customization.appId());
        node.put("label", customization.label());
        if (!customization.sections().isEmpty()) {
            node.putArray("sections").addAll(customization.sections().stream().map(entry -> (JsonNode) entry.deepCopy()).toList());
        }
        node.putArray("fields").addAll(customization.fields().stream().map(entry -> (JsonNode) entry.deepCopy()).toList());
        return node;
    }

    // ── Validation ──────────────────────────────────────────

    private ObjectNode validField(String appId, JsonNode node) {
        if (!node.isObject()) {
            throw new BaobabValidationException("A custom field must be an object.");
        }
        ObjectNode field = withoutDefaults(((ObjectNode) node).deepCopy());
        field.remove("custom");
        String fieldname = field.path("fieldname").asString("");
        String prefix = BaobabConstants.Customization.fieldPrefix(appId);
        if (!NAME.matcher(fieldname).matches() || !fieldname.startsWith(prefix) || fieldname.length() == prefix.length()) {
            throw new BaobabValidationException("Custom field names start with " + prefix + " and use lowercase letters, digits and _: " + fieldname);
        }
        if (field.path("fieldtype").asString("").isBlank()) {
            throw new BaobabValidationException("Custom field " + fieldname + " has no fieldtype.");
        }
        field.put("id", fieldname);
        return field;
    }

    /**
     * Drops top-level settings that only restate a default ({@code false}, {@code null} or empty text), so a
     * saved file shows what the developer chose. Every vant-flow field and section flag is off when absent.
     */
    private static ObjectNode withoutDefaults(ObjectNode element) {
        element.properties().removeIf(entry -> entry.getValue().isNull()
                || (entry.getValue().isBoolean() && !entry.getValue().asBoolean(false))
                || (entry.getValue().isString() && entry.getValue().asString("").isEmpty()));
        return element;
    }

    private ObjectNode validSection(String appId, JsonNode node) {
        if (!node.isObject()) {
            throw new BaobabValidationException("A custom section must be an object.");
        }
        ObjectNode section = withoutDefaults(((ObjectNode) node).deepCopy());
        section.remove("custom");
        String id = section.path("id").asString("");
        String prefix = BaobabConstants.Customization.fieldPrefix(appId) + "section_";
        if (!NAME.matcher(id).matches() || !id.startsWith(prefix) || id.length() == prefix.length()) {
            throw new BaobabValidationException("Custom section ids start with " + prefix + ": " + id);
        }
        ArrayNode columns = objectMapper.createArrayNode();
        int index = 1;
        for (JsonNode column : section.path("columns")) {
            String columnId = column.path("id").asString("");
            columns.addObject().put("id", columnId.startsWith(id) ? columnId : id + "_column_" + index).putArray("fields");
            index++;
        }
        if (columns.isEmpty()) {
            columns.addObject().put("id", id + "_column_1").putArray("fields");
        }
        section.set("columns", columns);
        return section;
    }

    private ObjectNode placementOf(JsonNode placement) {
        ObjectNode clean = objectMapper.createObjectNode();
        if (placement != null && placement.isObject()) {
            placement.properties().forEach(entry -> {
                if (PLACEMENT_KEYS.contains(entry.getKey()) && entry.getValue().isString() && !entry.getValue().asString("").isBlank()) {
                    clean.put(entry.getKey(), entry.getValue().asString(""));
                }
            });
        }
        return clean;
    }

    private ObjectNode entryOf(String kind, ObjectNode element, JsonNode placement) {
        ObjectNode entry = objectMapper.createObjectNode();
        entry.set(kind, element);
        entry.set(PLACEMENT, placementOf(placement));
        return entry;
    }

    private ObjectNode fileOf(String documentType, String kind, ObjectNode element, JsonNode placement) {
        ObjectNode file = objectMapper.createObjectNode();
        file.put(DOCUMENT_TYPE, documentType);
        file.set(PLACEMENT, placementOf(placement));
        file.set(kind, element);
        return file;
    }

    private ObjectNode sectionOf(List<JsonNode> fields) {
        ObjectNode section = objectMapper.createObjectNode();
        section.put("id", "baobab_custom_fields");
        ObjectNode column = section.putArray("columns").addObject();
        column.put("id", "baobab_custom_fields_column");
        column.putArray("fields").addAll(fields.stream().<JsonNode>map(JsonNode::deepCopy).toList());
        return section;
    }

    // ── Files ───────────────────────────────────────────────

    private void writeFiles(Path directory, Map<String, ObjectNode> files) {
        try {
            if (Files.isDirectory(directory)) {
                try (Stream<Path> existing = Files.list(directory)) {
                    for (Path path : existing.filter(path -> path.getFileName().toString().endsWith(".json")).toList()) {
                        if (!files.containsKey(path.getFileName().toString())) {
                            Files.delete(path);
                            sourceWrites.record(path);
                        }
                    }
                }
            }
            if (files.isEmpty()) {
                if (Files.isDirectory(directory)) {
                    try (Stream<Path> rest = Files.list(directory)) {
                        if (rest.findAny().isEmpty()) {
                            Files.delete(directory);
                        }
                    }
                }
                return;
            }
            Files.createDirectories(directory);
            for (Map.Entry<String, ObjectNode> file : files.entrySet()) {
                Path path = directory.resolve(file.getKey());
                objectMapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), file.getValue());
                sourceWrites.record(path);
            }
        } catch (IOException | JacksonException exception) {
            throw new BaobabConfigurationException("Failed to write customizations to " + directory, exception);
        }
    }
}
