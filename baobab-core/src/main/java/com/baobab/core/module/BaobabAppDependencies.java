package com.baobab.core.module;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Startup guard for app-to-app dependencies declared in {@code baobab-app.json}.
 * Entries look like {@code "customer"} or {@code "customer >=0.2.0,<1.0.0"}; the CLI enforces
 * version constraints when apps change, so the runtime only refuses missing or disabled providers.
 */
public final class BaobabAppDependencies {

    private static final Set<String> FRAMEWORK = Set.of("baobab-core", "baobab-server");
    private static final Pattern APP_NAME = Pattern.compile("^\\s*([a-z][a-z0-9-]*)");

    private BaobabAppDependencies() {
    }

    public static String appName(String dependency) {
        Matcher matcher = APP_NAME.matcher(dependency == null ? "" : dependency);
        if (!matcher.find()) {
            throw new IllegalArgumentException("Invalid app dependency: " + dependency);
        }
        return matcher.group(1);
    }

    public static List<String> unmet(List<BaobabAppManifest> enabledApps) {
        Set<String> available = new HashSet<>();
        for (BaobabAppManifest app : enabledApps) {
            available.add(app.appId());
            available.add(app.artifactId());
        }
        List<String> problems = new ArrayList<>();
        for (BaobabAppManifest app : enabledApps) {
            for (String dependency : app.dependencies()) {
                String name = appName(dependency);
                if (!FRAMEWORK.contains(name) && !available.contains(name)) {
                    problems.add(app.appId() + " requires " + dependency.trim() + " (not installed or disabled)");
                }
            }
        }
        return problems;
    }

    public static void requireSatisfied(List<BaobabAppManifest> enabledApps) {
        List<String> problems = unmet(enabledApps);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Unmet app dependencies: " + String.join("; ", problems)
                    + ". Install or enable the required apps with the Baobab CLI.");
        }
    }
}
