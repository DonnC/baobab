package com.baobab.server.config;

import com.baobab.core.module.InstalledAppsState;
import org.springframework.beans.factory.support.DefaultSingletonBeanRegistry;
import org.springframework.core.env.Profiles;
import tools.jackson.core.JacksonException;
import com.baobab.core.module.BaobabAppDependencies;
import com.baobab.core.module.BaobabAppManifest;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.env.Environment;
import org.springframework.core.Ordered;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;

public class InstalledAppComponentRegistrar implements BeanDefinitionRegistryPostProcessor, Ordered, EnvironmentAware {

    private static final String INSTALLED_APPS_FILE = ".baobab/installed-apps.json";
    private static final String WORKSPACE_PROPERTY = "baobab.bootstrap.workspaceRoot";
    private static final String WORKSPACE_PROPERTY_ALT = "baobab.bootstrap.workspace-root";
    private static final String WORKSPACE_ENV = "BAOBAB_WORKSPACE_ROOT";
    private static final Logger log = LoggerFactory.getLogger(InstalledAppComponentRegistrar.class);

    private final ObjectMapper objectMapper = JsonMapper.builderWithJackson2Defaults().build();
    private ClassLoader installedAppClassLoader;
    private Environment environment;

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) throws BeansException {
        List<DiscoveredAppModule> installedApps = discoverInstalledApps();
        BaobabAppDependencies.requireSatisfied(installedApps.stream().map(DiscoveredAppModule::manifest).toList());
        List<URL> classpathEntries = resolveClasspathEntries(installedApps);
        if (classpathEntries.isEmpty()) {
            log.info("No compiled installed app classes were found for dynamic component registration.");
            return;
        }

        installedAppClassLoader = new URLClassLoader(
                classpathEntries.toArray(URL[]::new),
                Thread.currentThread().getContextClassLoader());

        ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(registry, true);
        if (environment != null) scanner.setEnvironment(environment);
        scanner.setResourceLoader(new PathMatchingResourcePatternResolver(installedAppClassLoader));

        for (DiscoveredAppModule appModule : installedApps) {
            int registeredBeans = scanner.scan(appModule.manifest().packageName());
            log.info(
                    "Registered {} Spring component(s) for installed app {} from package {}",
                    registeredBeans,
                    appModule.manifest().appId(),
                    appModule.manifest().packageName());
        }
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
        if (installedAppClassLoader != null) {
            beanFactory.setBeanClassLoader(installedAppClassLoader);
            if (beanFactory instanceof DefaultSingletonBeanRegistry singletons
                    && installedAppClassLoader instanceof URLClassLoader loader) {
                singletons.registerDisposableBean("baobabInstalledAppClassLoader", loader::close);
            }
        }
    }

    ClassLoader installedClassLoader() { return installedAppClassLoader; }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    private List<DiscoveredAppModule> discoverInstalledApps() {
        BaobabBootstrapProperties bootstrapProperties = bootstrapProperties();
        Path workspaceRoot = resolveWorkspaceRoot();
        if (workspaceRoot == null) {
            log.info("Skipping installed app component registration because no Baobab workspace root was found.");
            return List.of();
        }

        Path installedAppsPath = workspaceRoot.resolve(INSTALLED_APPS_FILE).normalize();
        if (!Files.isRegularFile(installedAppsPath)) {
            log.info("Skipping installed app component registration because {} is missing.", installedAppsPath);
            return List.of();
        }

        Path appsRoot = workspaceRoot.resolve(bootstrapProperties.getAppsDirectory()).normalize();
        if (!Files.isDirectory(appsRoot)) {
            log.info("Skipping installed app component registration because {} is missing.", appsRoot);
            return List.of();
        }

        try {
            InstalledAppsState installedAppsState = objectMapper.readValue(installedAppsPath.toFile(), InstalledAppsState.class);
            Map<String, Path> moduleDirectoryByArtifactId = loadModuleDirectoriesByArtifactId(appsRoot);

            return installedAppsState.apps().stream()
                    // Apps turned off load too; AppsTurnedOff keeps their code from running until they are on.
                    .filter(InstalledAppsState.InstalledAppEntry::installed)
                    .sorted(Comparator.comparingInt(InstalledAppsState.InstalledAppEntry::installOrder))
                    .map(entry -> toDiscoveredApp(entry, moduleDirectoryByArtifactId))
                    .filter(appModule -> appModule != null)
                    .toList();
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to discover installed app components from " + installedAppsPath, exception);
        }
    }

    private Map<String, Path> loadModuleDirectoriesByArtifactId(Path appsRoot) throws IOException {
        Map<String, Path> moduleDirectoryByArtifactId = new HashMap<>();
        try (Stream<Path> stream = Files.list(appsRoot)) {
            List<Path> moduleDirs = stream.filter(Files::isDirectory).sorted().toList();
            for (Path moduleDir : moduleDirs) {
                Path manifestPath = WorkspaceAppResourceLoader.manifestPath(moduleDir);
                if (!Files.isRegularFile(manifestPath)) {
                    continue;
                }
                BaobabAppManifest manifest = objectMapper.readValue(manifestPath.toFile(), BaobabAppManifest.class);
                moduleDirectoryByArtifactId.put(manifest.artifactId(), moduleDir);
            }
        }
        return moduleDirectoryByArtifactId;
    }

    private DiscoveredAppModule toDiscoveredApp(
            InstalledAppsState.InstalledAppEntry entry,
            Map<String, Path> moduleDirectoryByArtifactId) {
        Path moduleDir = moduleDirectoryByArtifactId.get(entry.artifactId());
        if (moduleDir == null) {
            log.warn("Skipping installed app {} because artifact {} was not found in the workspace apps directory.",
                    entry.appId(), entry.artifactId());
            return null;
        }
        Path manifestPath = WorkspaceAppResourceLoader.manifestPath(moduleDir);
        try {
            BaobabAppManifest manifest = objectMapper.readValue(manifestPath.toFile(), BaobabAppManifest.class);
            return new DiscoveredAppModule(manifest, moduleDir);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Failed to load app manifest from " + manifestPath, exception);
        }
    }

    private Path resolveWorkspaceRoot() {
        try {
            return new BaobabWorkspaceLocator(bootstrapProperties()).workspaceRoot();
        } catch (Exception exception) {
            log.warn("Unable to resolve Baobab workspace root for installed app component registration: {}",
                    exception.getMessage());
            return null;
        }
    }

    private BaobabBootstrapProperties bootstrapProperties() {
        BaobabBootstrapProperties properties = environment == null
                ? new BaobabBootstrapProperties()
                : Binder.get(environment)
                        .bind("baobab.bootstrap", BaobabBootstrapProperties.class)
                        .orElseGet(BaobabBootstrapProperties::new);

        String configuredRoot = System.getProperty(WORKSPACE_PROPERTY);
        if (configuredRoot == null || configuredRoot.isBlank()) {
            configuredRoot = System.getProperty(WORKSPACE_PROPERTY_ALT);
        }
        if (configuredRoot == null || configuredRoot.isBlank()) {
            configuredRoot = System.getenv(WORKSPACE_ENV);
        }
        if (configuredRoot != null && !configuredRoot.isBlank()) {
            properties.setWorkspaceRoot(configuredRoot);
        }
        return properties;
    }

    private List<URL> resolveClasspathEntries(List<DiscoveredAppModule> installedApps) {
        List<URL> entries = new ArrayList<>();
        for (DiscoveredAppModule appModule : installedApps) {
            addIfExists(entries, appModule.moduleDir().resolve("target").resolve("classes"));
            addJarsIfExists(entries, appModule.moduleDir().resolve("target").resolve("runtime-lib"));
            // An app's test code is for its own tests and the framework's; a running server never loads it.
            if (environment != null && environment.acceptsProfiles(Profiles.of("test"))) {
                addIfExists(entries, appModule.moduleDir().resolve("target").resolve("test-classes"));
            }
            addIfExists(entries, appModule.moduleDir().resolve("classes"));
            addJarsIfExists(entries, appModule.moduleDir());
            addJarsIfExists(entries, appModule.moduleDir().resolve("lib"));
        }
        return entries;
    }

    private void addIfExists(List<URL> entries, Path path) {
        if (!Files.exists(path)) {
            return;
        }
        try {
            entries.add(path.toUri().toURL());
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to register installed app classpath entry " + path, exception);
        }
    }

    private void addJarsIfExists(List<URL> entries, Path directory) {
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> stream = Files.list(directory)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .sorted()
                    .forEach(path -> addIfExists(entries, path));
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to register installed app jars from " + directory, exception);
        }
    }

    private record DiscoveredAppModule(BaobabAppManifest manifest, Path moduleDir) {
    }
}
