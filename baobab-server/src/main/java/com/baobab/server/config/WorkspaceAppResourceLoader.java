package com.baobab.server.config;

import com.baobab.core.module.InstalledAppsState;
import com.baobab.core.utils.BaobabConstants;
import java.util.ArrayList;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.zip.ZipFile;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.core.JacksonException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceFiles;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.exception.BaobabConfigurationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@Component
public class WorkspaceAppResourceLoader {

    private static final String APP_MANIFEST_FILE = "baobab-app.json";
    private static final String METADATA_DIRECTORY = "src/main/resources/baobab/metadata";
    private static final String DEPLOYED_METADATA_DIRECTORY = "baobab/metadata";
    private static final String AUTHORING_DIRECTORY = "src/main/resources/baobab/authoring";
    private static final String DEPLOYED_AUTHORING_DIRECTORY = "baobab/authoring";
    private static final String WEB_PAGE_DIRECTORY = "src/main/resources/baobab/web-pages";
    private static final String DEPLOYED_WEB_PAGE_DIRECTORY = "baobab/web-pages";
    private static final String PRINT_LAYOUT_DIRECTORY = "src/main/resources/baobab/print-layouts";
    private static final String DEPLOYED_PRINT_LAYOUT_DIRECTORY = "baobab/print-layouts";
    private static final String REPORT_DIRECTORY = "src/main/resources/baobab/reports";
    private static final String DEPLOYED_REPORT_DIRECTORY = "baobab/reports";
    private static final String CLIENT_SCRIPT_DIRECTORY = "src/main/resources/baobab/client-scripts";
    private static final String DEPLOYED_CLIENT_SCRIPT_DIRECTORY = "baobab/client-scripts";
    private static final String DATA_DIRECTORY = "src/main/resources/baobab/data";
    private static final String DEPLOYED_DATA_PREFIX = "baobab/data/";
    private static final String HOME_FILE = "src/main/resources/baobab/home.page.json";
    private static final String DEPLOYED_HOME_FILE = "baobab/home.page.json";
    private static final String ROLE_DIRECTORY = "src/main/resources/baobab/roles";
    private static final String DEPLOYED_ROLE_DIRECTORY = "baobab/roles";
    private static final String WORKFLOW_DIRECTORY = "src/main/resources/baobab/workflows";
    private static final String DEPLOYED_WORKFLOW_DIRECTORY = "baobab/workflows";
    private static final String RELATION_DIRECTORY = "src/main/resources/baobab/relations";
    private static final String DEPLOYED_RELATION_DIRECTORY = "baobab/relations";
    private static final String CHANGELOG_DIRECTORY = "src/main/resources/db/changelog/updates";
    private static final String DEPLOYED_CHANGELOG_DIRECTORY = "db/changelog/updates";

    private final BaobabWorkspaceLocator workspaceLocator;
    private final ObjectMapper objectMapper;

    public WorkspaceAppResourceLoader(BaobabWorkspaceLocator workspaceLocator, ObjectMapper objectMapper) {
        this.workspaceLocator = workspaceLocator;
        this.objectMapper = objectMapper;
    }

    public List<BaobabAppManifest> loadInstalledAppManifests() {
        return installedAppModules().stream()
                .map(InstalledAppModule::manifest)
                .toList();
    }

    public List<ConfiguredAppModule> configuredAppModules() {
        Map<String, Path> moduleByArtifactId = new HashMap<>();
        for (Path moduleDir : appModuleDirectories()) {
            Path manifestPath = manifestPath(moduleDir);
            if (Files.isRegularFile(manifestPath)) {
                BaobabAppManifest manifest = readAppManifest(manifestPath);
                moduleByArtifactId.put(manifest.artifactId(), moduleDir);
            }
        }

        InstalledAppsState state = readInstalledAppsState();
        return state.apps().stream()
                .sorted(Comparator.comparingInt(InstalledAppsState.InstalledAppEntry::installOrder))
                // An uninstalled app may have had its folder removed since; it is not loaded, so it cannot block startup.
                .filter(entry -> moduleByArtifactId.containsKey(entry.artifactId()) || (entry.installed() && entry.enabled()))
                .map(entry -> toConfiguredAppModule(entry, moduleByArtifactId))
                .toList();
    }

    public List<BResourceDefinition> loadInstalledAppMetadata() {
        return installedAppModules().stream()
                .flatMap(module -> resourceFiles(metadataDirectory(module.moduleDir()), ".bresource.json").stream())
                .map(this::readDefinition)
                .sorted(Comparator.comparing(BResourceDefinition::resourceName))
                .toList();
    }

    public List<JsonNode> loadInstalledAppAuthoringSchemas() {
        return installedAppModules().stream()
                .flatMap(module -> resourceFiles(authoringDirectory(module.moduleDir()), ".document.json").stream())
                .map(this::readJson)
                .sorted(Comparator.comparing(schema -> schema.path("name").asString("")))
                .toList();
    }

    public List<JsonNode> loadInstalledAppWebPageSeeds() {
        return installedAppModules().stream()
                .flatMap(module -> resourceFiles(webPageDirectory(module.moduleDir()), ".webpage.json").stream())
                .map(this::readJson)
                .sorted(Comparator.comparing(schema -> schema.path("route_path").asString("")))
                .toList();
    }

    /** Print layouts installed apps ship as {@code baobab/print-layouts/*.printlayout.json}. */
    public List<JsonNode> loadInstalledAppPrintLayouts() {
        return installedAppModules().stream()
                .flatMap(module -> resourceFiles(firstExistingDirectory(module.moduleDir().resolve(PRINT_LAYOUT_DIRECTORY),
                        module.moduleDir().resolve(DEPLOYED_PRINT_LAYOUT_DIRECTORY)), ".printlayout.json").stream())
                .map(this::readJson)
                .sorted(Comparator.comparing(layout -> layout.path("layout_key").asString("")))
                .toList();
    }

    /** The reports installed apps ship as {@code baobab/reports/*.report.json}. */
    public List<JsonNode> loadInstalledAppReports() {
        return installedAppModules().stream()
                .flatMap(module -> resourceFiles(firstExistingDirectory(module.moduleDir().resolve(REPORT_DIRECTORY),
                        module.moduleDir().resolve(DEPLOYED_REPORT_DIRECTORY)), ".report.json").stream())
                .map(this::readJson)
                .sorted(Comparator.comparing(report -> report.path("report_key").asString("")))
                .toList();
    }

    /** The home page an installed app ships as {@code baobab/home.page.json}. */
    public Optional<JsonNode> loadAppHome(String appId) {
        return installedAppModules().stream()
                .filter(module -> module.manifest().appId().equals(appId))
                .flatMap(module -> Stream.of(module.moduleDir().resolve(HOME_FILE), module.moduleDir().resolve(DEPLOYED_HOME_FILE)))
                .filter(Files::isRegularFile)
                .findFirst()
                .map(this::readJson);
    }

    /** Where an app kept as source here has its home page, whether or not it has one yet. */
    public Optional<Path> appHomeSource(String appId) {
        return findConfiguredAppModule(appId).map(ConfiguredAppModule::moduleDir)
                .filter(WorkspaceAppResourceLoader::hasSource).map(module -> module.resolve(HOME_FILE));
    }

    /** The roles each installed app ships, as {@code baobab/roles/*.role.json}, with the app they came from. */
    public List<AppRoleFile> loadInstalledAppRoles() {
        return installedAppModules().stream()
                .flatMap(module -> resourceFiles(firstExistingDirectory(
                        module.moduleDir().resolve(ROLE_DIRECTORY),
                        module.moduleDir().resolve(DEPLOYED_ROLE_DIRECTORY)), ".role.json").stream()
                        .map(path -> new AppRoleFile(module.manifest().appId(), path.getFileName().toString(), readJson(path))))
                .toList();
    }

    public record AppRoleFile(String appId, String fileName, JsonNode role) {
    }

    /** Relation files of installed app folders ({@code baobab/relations/*.relations.json}). */
    public List<AppRoleFile> loadInstalledAppRelations() {
        return installedAppModules().stream()
                .flatMap(module -> resourceFiles(firstExistingDirectory(
                        module.moduleDir().resolve(RELATION_DIRECTORY),
                        module.moduleDir().resolve(DEPLOYED_RELATION_DIRECTORY)), ".relations.json").stream()
                        .map(path -> new AppRoleFile(module.manifest().appId(), path.getFileName().toString(), readJson(path))))
                .toList();
    }

    /** Workflow files of installed app folders ({@code baobab/workflows/*.workflow.json}). */
    public List<AppRoleFile> loadInstalledAppWorkflows() {
        return installedAppModules().stream()
                .flatMap(module -> resourceFiles(firstExistingDirectory(
                        module.moduleDir().resolve(WORKFLOW_DIRECTORY),
                        module.moduleDir().resolve(DEPLOYED_WORKFLOW_DIRECTORY)), ".workflow.json").stream()
                        .map(path -> new AppRoleFile(module.manifest().appId(), path.getFileName().toString(), readJson(path))))
                .toList();
    }

    /**
     * The records each installed app ships under {@code baobab/data/}: {@code seed/*.json}, which every workspace gets,
     * and {@code sample/*.json}, which loads only when someone asked for it. Files come in name order, from
     * {@code src/main/resources} in a clone or from the app's jar on a server.
     */
    /** The framework's own seed records, such as default notification templates; they load like an app's seed data. */
    static final String FRAMEWORK_DATA_PATTERN = "classpath*:/baobab/data/framework/*.json";
    public static final String FRAMEWORK_APP_ID = "baobab";

    public List<AppData> loadAppData() {
        List<AppData> data = new ArrayList<>();
        SortedMap<String, JsonNode> framework = frameworkData();
        if (!framework.isEmpty())
            data.add(new AppData(FRAMEWORK_APP_ID, "baobab-server", framework, new TreeMap<>(), false));
        data.addAll(installedAppData());
        return data;
    }

    private SortedMap<String, JsonNode> frameworkData() {
        SortedMap<String, JsonNode> files = new TreeMap<>();
        try {
            for (Resource resource
                    : new PathMatchingResourcePatternResolver().getResources(FRAMEWORK_DATA_PATTERN)) {
                try (var input = resource.getInputStream()) {
                    files.put(resource.getFilename(), objectMapper.readTree(input));
                }
            }
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to read the framework's seed records", exception);
        }
        return files;
    }

    private List<AppData> installedAppData() {
        return configuredAppModules().stream()
                .filter(configured -> configured.entry().installed() && configured.entry().enabled())
                .map(configured -> new AppData(
                        configured.manifest().appId(),
                        configured.manifest().artifactId(),
                        dataFiles(configured.moduleDir(), "seed"),
                        dataFiles(configured.moduleDir(), "sample"),
                        configured.entry().sampleData()))
                .filter(data -> !data.seed().isEmpty() || (data.sampleRequested() && !data.sample().isEmpty()))
                .toList();
    }

    /** An app's seed and sample files, each by file name, and whether its sample records were asked for. */
    public record AppData(String appId, String artifactId, SortedMap<String, JsonNode> seed,
                          SortedMap<String, JsonNode> sample, boolean sampleRequested) {
    }

    private SortedMap<String, JsonNode> dataFiles(Path moduleDir, String kind) {
        SortedMap<String, JsonNode> files = new TreeMap<>();
        Path source = moduleDir.resolve(DATA_DIRECTORY).resolve(kind);
        if (Files.isDirectory(moduleDir.resolve(DATA_DIRECTORY))) {
            resourceFiles(source, ".json").forEach(path -> files.put(path.getFileName().toString(), readJson(path)));
            return files;
        }
        String prefix = DEPLOYED_DATA_PREFIX + kind + "/";
        for (Path jar : resourceFiles(moduleDir, ".jar")) {
            try (ZipFile archive = new ZipFile(jar.toFile())) {
                var entries = archive.entries();
                while (entries.hasMoreElements()) {
                    var entry = entries.nextElement();
                    String name = entry.getName();
                    if (name.startsWith(prefix) && name.endsWith(".json") && name.indexOf('/', prefix.length()) < 0) {
                        try (var input = archive.getInputStream(entry)) {
                            files.put(name.substring(prefix.length()), objectMapper.readTree(input));
                        }
                    }
                }
            } catch (IOException | JacksonException exception) {
                throw new IllegalStateException("Failed to read app data from " + jar, exception);
            }
        }
        return files;
    }

    /**
     * The customizations each installed app ships, in install order: one file per custom field and per custom
     * section, under {@code baobab/customizations/<Document>/}.
     */
    public List<AppCustomizationFile> loadInstalledAppCustomizations() {
        List<AppCustomizationFile> files = new ArrayList<>();
        for (InstalledAppModule module : installedAppModules()) {
            Path root = firstExistingDirectory(
                    module.moduleDir().resolve(BaobabConstants.Customization.SOURCE_DIRECTORY),
                    module.moduleDir().resolve(BaobabConstants.Customization.DEPLOYED_DIRECTORY));
            for (Path documentDir : subdirectories(root)) {
                String documentType = documentDir.getFileName().toString();
                for (Path file : resourceFiles(documentDir, ".json")) {
                    files.add(new AppCustomizationFile(module.manifest().appId(), module.manifest().appLabel(),
                            documentType, file.getFileName().toString(), readJson(file)));
                }
            }
        }
        return files;
    }

    /** A customization file and the app and document it belongs to. */
    public record AppCustomizationFile(String appId, String appLabel, String documentType, String fileName, JsonNode content) {
    }

    /**
     * Where an app's customizations are written: only an app whose source is in this workspace has one. Packaged
     * apps are changed by releasing a new version, never edited in place.
     */
    public Optional<Path> customizationSourceDirectory(String appId) {
        return installedAppModules().stream()
                .filter(module -> module.manifest().appId().equals(appId))
                .map(InstalledAppModule::moduleDir)
                .filter(WorkspaceAppResourceLoader::hasSource)
                .map(moduleDir -> moduleDir.resolve(BaobabConstants.Customization.SOURCE_DIRECTORY))
                .findFirst();
    }

    /** True when the app that owns {@code moduleKey} is installed from source in this workspace. */
    public boolean isSourceApp(String moduleKey) {
        return findConfiguredAppModule(moduleKey).map(ConfiguredAppModule::moduleDir).filter(WorkspaceAppResourceLoader::hasSource).isPresent();
    }

    /** True when {@code moduleKey} belongs to an installed app shipped as a package rather than as source. */
    public boolean isPackagedApp(String moduleKey) {
        return findConfiguredAppModule(moduleKey).map(ConfiguredAppModule::moduleDir).filter(dir -> !hasSource(dir)).isPresent();
    }

    private static boolean hasSource(Path moduleDir) {
        return Files.isRegularFile(moduleDir.resolve("src/main/resources").resolve(APP_MANIFEST_FILE));
    }

    private List<Path> subdirectories(Path directory) {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(directory)) {
            return stream.filter(Files::isDirectory).sorted().toList();
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to read app customizations from " + directory, exception);
        }
    }

    /** The form scripts each installed app ships, as {@code baobab/client-scripts/<Document>.js}. */
    public List<AppClientScript> loadInstalledAppClientScripts() {
        return installedAppModules().stream()
                .flatMap(module -> resourceFiles(firstExistingDirectory(
                        module.moduleDir().resolve(CLIENT_SCRIPT_DIRECTORY),
                        module.moduleDir().resolve(DEPLOYED_CLIENT_SCRIPT_DIRECTORY)), ".js").stream()
                        .map(path -> new AppClientScript(module.manifest().appId(), path.getFileName().toString(), readText(path))))
                .toList();
    }

    /** A form script and the file it came from; the file name, without {@code .js}, names the document. */
    public record AppClientScript(String appId, String fileName, String script) {
        public String documentType() {
            return fileName.substring(0, fileName.length() - ".js".length());
        }
    }

    private String readText(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to read " + path, exception);
        }
    }

    public List<InstalledAppModule> installedAppModules() {
        return configuredAppModules().stream()
                // Apps turned off load too, so turning one on needs no restart; AppsTurnedOff closes them meanwhile.
                .filter(configured -> configured.entry().installed())
                .map(configured -> new InstalledAppModule(
                        configured.manifest(),
                        configured.moduleDir(),
                        configured.changelogFiles()))
                .toList();
    }

    public Optional<ConfiguredAppModule> findConfiguredAppModule(String moduleKey) {
        if (moduleKey == null || moduleKey.isBlank()) {
            return Optional.empty();
        }
        return configuredAppModules().stream()
                .filter(configured -> matchesModuleKey(configured.manifest(), moduleKey))
                .findFirst();
    }

    private List<Path> appModuleDirectories() {
        try (Stream<Path> stream = Files.list(workspaceLocator.appsRoot())) {
            return stream
                    .filter(Files::isDirectory)
                    .sorted()
                    .toList();
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to list installed app directories", exception);
        }
    }

    private InstalledAppsState readInstalledAppsState() {
        Path statePath = workspaceLocator.installedAppsStatePath();
        if (!Files.isRegularFile(statePath)) {
            // A fresh clone has no apps installed yet; the CLI treats a missing file the same way.
            return new InstalledAppsState(1, List.of());
        }
        try {
            return objectMapper.readValue(statePath.toFile(), InstalledAppsState.class);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Failed to read installed apps state from " + statePath, exception);
        }
    }

    /** An app's manifest: under src/main/resources in a source checkout, at the root of a deployed app. */
    static Path manifestPath(Path moduleDir) {
        Path sourceManifest = moduleDir.resolve("src/main/resources").resolve(APP_MANIFEST_FILE);
        if (Files.isRegularFile(sourceManifest)) {
            return sourceManifest;
        }
        return moduleDir.resolve(APP_MANIFEST_FILE);
    }

    private List<Path> resourceFiles(Path directory, String suffix) {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(directory)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(suffix))
                    .sorted()
                    .toList();
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to read installed app resources from " + directory, exception);
        }
    }

    private BaobabAppManifest readAppManifest(Path manifestPath) {
        try {
            return objectMapper.readValue(manifestPath.toFile(), BaobabAppManifest.class);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Failed to load app manifest from " + manifestPath, exception);
        }
    }

    private BResourceDefinition readDefinition(Path resourcePath) {
        try {
            return BResourceFiles.requireFileName(objectMapper.readValue(resourcePath.toFile(), BResourceDefinition.class),
                    resourcePath.getFileName().toString());
        } catch (JacksonException exception) {
            throw new IllegalStateException("Failed to load metadata from " + resourcePath, exception);
        }
    }

    private JsonNode readJson(Path resourcePath) {
        try {
            return objectMapper.readTree(resourcePath.toFile());
        } catch (JacksonException exception) {
            throw new IllegalStateException("Failed to load authoring schema from " + resourcePath, exception);
        }
    }

    private ConfiguredAppModule toConfiguredAppModule(
            InstalledAppsState.InstalledAppEntry entry,
            Map<String, Path> moduleByArtifactId) {
        Path moduleDir = moduleByArtifactId.get(entry.artifactId());
        if (moduleDir == null) {
            throw new BaobabConfigurationException("Installed app " + entry.appId() + " has no folder baobab-apps/" + entry.artifactId()
                    + ". Put the app back, or run `baobab app uninstall " + entry.appId() + "`.");
        }
        BaobabAppManifest manifest = readAppManifest(manifestPath(moduleDir));
        return new ConfiguredAppModule(
                entry,
                manifest,
                moduleDir,
                resourceFiles(changelogDirectory(moduleDir), ".xml"));
    }

    private Path metadataDirectory(Path moduleDir) {
        return firstExistingDirectory(
                moduleDir.resolve(METADATA_DIRECTORY),
                moduleDir.resolve(DEPLOYED_METADATA_DIRECTORY));
    }

    private Path authoringDirectory(Path moduleDir) {
        return firstExistingDirectory(
                moduleDir.resolve(AUTHORING_DIRECTORY),
                moduleDir.resolve(DEPLOYED_AUTHORING_DIRECTORY));
    }

    private Path changelogDirectory(Path moduleDir) {
        return firstExistingDirectory(
                moduleDir.resolve(CHANGELOG_DIRECTORY),
                moduleDir.resolve(DEPLOYED_CHANGELOG_DIRECTORY));
    }

    private Path webPageDirectory(Path moduleDir) {
        return firstExistingDirectory(
                moduleDir.resolve(WEB_PAGE_DIRECTORY),
                moduleDir.resolve(DEPLOYED_WEB_PAGE_DIRECTORY));
    }

    private Path firstExistingDirectory(Path primary, Path fallback) {
        if (Files.isDirectory(primary)) {
            return primary;
        }
        return fallback;
    }

    public record ConfiguredAppModule(
            InstalledAppsState.InstalledAppEntry entry,
            BaobabAppManifest manifest,
            Path moduleDir,
            List<Path> changelogFiles) {
    }

    public record InstalledAppModule(
            BaobabAppManifest manifest,
            Path moduleDir,
            List<Path> changelogFiles) {
    }

    private boolean matchesModuleKey(BaobabAppManifest manifest, String moduleKey) {
        return moduleKey.equals(manifest.appId())
                || moduleKey.equals(manifest.appName())
                || moduleKey.equals(manifest.artifactId());
    }
}
