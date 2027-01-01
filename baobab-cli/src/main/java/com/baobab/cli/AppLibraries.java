package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

/**
 * The libraries apps bring beyond the framework's own. The server loads them beside its jar; a library in another
 * version than the framework's or another app's would break one of them, so it is refused before the start.
 */
final class AppLibraries {

    private static final Pattern JAR = Pattern.compile("(.+?)-(\\d[^-]*(?:-[A-Za-z][\\w.]*)?)\\.jar");

    private AppLibraries() {
    }

    /** The arguments that start the server jar with the apps' libraries. */
    static List<String> serverArguments(Workspace workspace, Path serverJar) {
        Map<String, Path> libraries = libraries(workspace, serverJar);
        if (libraries.isEmpty()) return List.of("-jar", serverJar.toString());
        return launcher(libraries.values().stream().toList(), serverJar);
    }

    /** The server started with these jars beside it: the app libraries go on the parent class loader's path. */
    static List<String> launcher(List<Path> jars, Path serverJar) {
        List<String> uris = jars.stream().map(jar -> jar.toAbsolutePath().toUri().toString()).toList();
        if (uris.stream().anyMatch(uri -> uri.contains(","))) {
            throw new BaobabConfigurationException("An app library's path contains a comma, which the server cannot load. Move the workspace.");
        }
        // Optional Spring configurations are loaded by the parent class loader, so app libraries go on its path.
        return List.of("-Dloader.path=" + String.join(",", uris), "-cp", serverJar.toString(),
                "org.springframework.boot.loader.launch.PropertiesLauncher");
    }

    /**
     * The libraries the installed apps bring beyond the framework's own, one jar per library, by artifact. While
     * developing, a version clash is refused; on a server it is shown and the copy that loads is kept, since an app
     * built with another Baobab version is installed as it is.
     */
    static Map<String, Path> libraries(Workspace workspace, Path serverJar) {
        boolean strict = !workspace.isServer();
        Map<String, Set<String>> framework = frameworkLibraries(serverJar);
        List<InstalledAppEntry> apps = workspace.loadedApps();
        Set<String> appArtifacts = apps.stream().map(InstalledAppEntry::artifactId).collect(Collectors.toSet());
        Map<String, String> chosen = new HashMap<>();
        Map<String, Path> libraries = new LinkedHashMap<>();
        for (InstalledAppEntry app : apps) {
            for (Path jar : beyondFramework(app.appId(), workspace.apps().resolve(app.artifactId()), framework, appArtifacts, strict)) {
                String[] coordinates = coordinates(jar.getFileName().toString());
                String earlier = chosen.putIfAbsent(coordinates[0], coordinates[1] + " (" + app.appId() + ")");
                if (earlier != null && !earlier.startsWith(coordinates[1] + " ")) {
                    String clash = "App " + app.appId() + " brings " + coordinates[0] + " " + coordinates[1] + ", but another app brings " + earlier;
                    if (strict) throw new BaobabConfigurationException(clash + ". Use one version in both.");
                    Terminal.warn(clash + "; the first loads.");
                }
                libraries.putIfAbsent(coordinates[0], jar);
            }
        }
        return libraries;
    }

    /**
     * The libraries one app brings that the framework lacks; apps are loaded as apps, not as libraries. Refuses a
     * library the framework has in another version: Baobab's copy is the one that loads, so the app must use it.
     */
    static List<Path> beyondFramework(String appId, Path module, Map<String, Set<String>> framework, Set<String> appArtifacts, boolean strict) {
        List<Path> extra = new ArrayList<>();
        for (Path jar : jars(module.resolve("lib"), module.resolve("target/runtime-lib"))) {
            String[] coordinates = coordinates(jar.getFileName().toString());
            if (appArtifacts.contains(coordinates[0])) continue;
            Set<String> frameworkVersions = framework.get(coordinates[0]);
            if (frameworkVersions != null) {
                if (!frameworkVersions.contains(coordinates[1])) {
                    String clash = "App " + appId + " brings " + coordinates[0] + " " + coordinates[1] + ", but Baobab uses "
                            + String.join(" and ", new TreeSet<>(frameworkVersions));
                    if (strict) throw new BaobabConfigurationException(clash + ". Use Baobab's version in the app's pom.xml, or mark the dependency provided.");
                    Terminal.warn(clash + "; Baobab's loads.");
                }
                continue;
            }
            extra.add(jar);
        }
        return extra;
    }

    /** {artifact, version} from a jar's file name; the version is empty when the name has none. */
    static String[] coordinates(String fileName) {
        Matcher matcher = JAR.matcher(fileName);
        return matcher.matches() ? new String[]{matcher.group(1), matcher.group(2)}
                : new String[]{fileName.replaceFirst("\\.jar$", ""), ""};
    }

    /** Artifact to versions: the server can hold two major versions of one library, such as Jackson 2 and 3. */
    static Map<String, Set<String>> frameworkLibraries(Path serverJar) {
        Map<String, Set<String>> libraries = new HashMap<>();
        try (ZipFile zip = new ZipFile(serverJar.toFile())) {
            zip.stream().map(entry -> entry.getName()).filter(name -> name.startsWith("BOOT-INF/lib/") && name.endsWith(".jar"))
                    .map(name -> coordinates(name.substring("BOOT-INF/lib/".length())))
                    .forEach(coordinates -> libraries.computeIfAbsent(coordinates[0], name -> new HashSet<>()).add(coordinates[1]));
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot read " + serverJar + ": " + error.getMessage(), error);
        }
        return libraries;
    }

    private static List<Path> jars(Path... folders) {
        List<Path> jars = new ArrayList<>();
        for (Path folder : folders) {
            if (!Files.isDirectory(folder)) continue;
            try (Stream<Path> files = Files.list(folder)) {
                files.filter(file -> file.getFileName().toString().endsWith(".jar")).sorted().forEach(jars::add);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }
        return jars;
    }
}
