package com.baobab.core.module;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * App-to-app dependencies declared in {@code baobab-app.json}. Entries are an app id (or artifact id), optionally with
 * comma-separated version constraints: {@code "customer"}, {@code "customer >=0.2.0,<1.0.0"}, {@code "messaging ==1.4.2"}.
 * The server checks them at startup and the CLI before it changes apps, with this one rule.
 */
public final class BaobabAppDependencies {

    private static final Set<String> FRAMEWORK = Set.of("baobab-core", "baobab-server");
    private static final Pattern APP_NAME = Pattern.compile("^\\s*([a-z][a-z0-9-]*)");
    private static final Pattern SPEC = Pattern.compile("\\s*([a-z][a-z0-9-]*)\\s*(.*?)\\s*");
    private static final Pattern VERSION = Pattern.compile("\\s*v?(\\d+(?:\\.\\d+)*)(.*?)\\s*");
    private static final List<String> OPERATORS = List.of(">=", "<=", "==", "!=", ">", "<");

    private BaobabAppDependencies() {
    }

    /** One version condition, such as {@code >=0.2.0}. */
    public record Constraint(String operator, String version) {
        boolean allows(String actual) {
            int order = compareVersions(actual, version);
            return switch (operator) {
                case ">=" -> order >= 0;
                case "<=" -> order <= 0;
                case ">" -> order > 0;
                case "<" -> order < 0;
                case "!=" -> order != 0;
                default -> order == 0;
            };
        }

        @Override
        public String toString() {
            return operator + version;
        }
    }

    /** An app and the versions of it that are accepted. */
    public record Requirement(String app, List<Constraint> constraints) {
        public boolean allows(String version) {
            return constraints.stream().allMatch(constraint -> constraint.allows(version));
        }

        @Override
        public String toString() {
            return constraints.isEmpty() ? app : app + " " + String.join(",", constraints.stream().map(Constraint::toString).toList());
        }
    }

    public static String appName(String dependency) {
        Matcher matcher = APP_NAME.matcher(dependency == null ? "" : dependency);
        if (!matcher.find()) {
            throw new IllegalArgumentException("Invalid app dependency: " + dependency);
        }
        return matcher.group(1);
    }

    public static Requirement parse(String dependency) {
        Matcher matcher = SPEC.matcher(dependency == null ? "" : dependency);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Invalid app dependency: " + dependency);
        }
        List<Constraint> constraints = new ArrayList<>();
        for (String part : matcher.group(2).split(",")) {
            String condition = part.strip();
            if (condition.isEmpty()) continue;
            String operator = OPERATORS.stream().filter(condition::startsWith).findFirst().orElse("==");
            String version = condition.startsWith(operator) ? condition.substring(operator.length()).strip() : condition;
            compareVersions(version, version); // Refuses a version it cannot read.
            constraints.add(new Constraint(operator, version));
        }
        return new Requirement(matcher.group(1), List.copyOf(constraints));
    }

    /**
     * Orders versions by their numbers, ignoring trailing zeros ({@code 1.0} equals {@code 1}); a version with a
     * suffix such as {@code -SNAPSHOT} comes before the release with the same numbers.
     */
    public static int compareVersions(String left, String right) {
        Matcher a = version(left);
        Matcher b = version(right);
        List<Integer> x = numbers(a.group(1));
        List<Integer> y = numbers(b.group(1));
        for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
            int difference = Integer.compare(i < x.size() ? x.get(i) : 0, i < y.size() ? y.get(i) : 0);
            if (difference != 0) return difference;
        }
        return Boolean.compare(a.group(2).isEmpty(), b.group(2).isEmpty());
    }

    private static Matcher version(String text) {
        Matcher matcher = VERSION.matcher(text == null ? "" : text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Unsupported app version: " + text);
        }
        return matcher;
    }

    private static List<Integer> numbers(String dotted) {
        List<Integer> numbers = new ArrayList<>();
        for (String part : dotted.split("\\.")) numbers.add(Integer.parseInt(part));
        return numbers;
    }

    /** What is wrong with a set of apps that would be on together; empty when nothing is. */
    public static List<String> unmet(List<BaobabAppManifest> enabledApps) {
        Map<String, BaobabAppManifest> available = new HashMap<>();
        for (BaobabAppManifest app : enabledApps) {
            available.put(app.appId(), app);
            available.put(app.artifactId(), app);
        }
        List<String> problems = new ArrayList<>();
        for (BaobabAppManifest app : enabledApps) {
            for (String dependency : app.dependencies()) {
                Requirement requirement = parse(dependency);
                if (FRAMEWORK.contains(requirement.app())) continue;
                BaobabAppManifest provider = available.get(requirement.app());
                if (provider == null) {
                    problems.add(app.appId() + " requires " + requirement + " (not installed or disabled)");
                } else if (provider == app) {
                    problems.add(app.appId() + " cannot depend on itself");
                } else if (!requirement.allows(provider.version())) {
                    problems.add(app.appId() + " requires " + requirement + " (installed " + provider.version() + ")");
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
