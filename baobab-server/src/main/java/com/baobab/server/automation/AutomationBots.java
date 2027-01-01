package com.baobab.server.automation;

import com.baobab.core.automation.AutomationDefinition;
import com.baobab.core.automation.AutomationStep;
import com.baobab.core.automation.AutomationValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppRegistry;
import java.math.BigInteger;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.ClassUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Every bot this tenant can run, native or external, in one place: what people search in Desk, what other bots
 * look up before starting a child, and what the Automation Bot document shows.
 */
@Service
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class AutomationBots {
    /** One bot version. {@code app} is the installed app that ships a native bot, or empty for an external one. */
    public record Bot(String name, String version, String title, String description, Set<String> documents, String runtime,
                      String app, String principal, int steps, Set<String> startRoles, int triggers, AutomationDefinition definition) {
        public String key() { return name + "@" + version; }
    }

    private final AutomationCatalog catalog;
    private final ObjectProvider<AutomationStep> nativeSteps;
    private final ObjectProvider<BaobabAppRegistry> apps;
    private final ObjectProvider<BResourceRegistry> documents;

    public AutomationBots(AutomationCatalog catalog, ObjectProvider<AutomationStep> nativeSteps, ObjectProvider<BaobabAppRegistry> apps,
                          ObjectProvider<BResourceRegistry> documents) {
        this.catalog = catalog;
        this.nativeSteps = nativeSteps;
        this.apps = apps;
        this.documents = documents;
    }

    public List<Bot> all() {
        Map<String, String> nativeOwners = nativeSteps.orderedStream().collect(Collectors.toMap(AutomationStep::implementation,
                step -> owningApp(ClassUtils.getUserClass(step).getName()), (first, second) -> first));
        var registrations = catalog.registrations().stream().collect(Collectors.toMap(
                r -> r.definition().name() + "@" + r.definition().version(), Function.identity(), (first, second) -> first));
        return catalog.definitions().stream().map(definition -> {
            var registration = registrations.get(definition.name() + "@" + definition.version());
            var implementations = definition.nodes().values().stream().map(AutomationDefinition.Node::implementation).toList();
            boolean inApp = nativeOwners.keySet().containsAll(implementations);
            String runtime = registration != null ? registration.runtime() : inApp ? "in_app" : "unassigned";
            String app = inApp ? implementations.stream().map(nativeOwners::get).filter(a -> !a.isEmpty()).findFirst().orElse("") : "";
            // A bot may declare documents from apps that are not installed here; it works on them once they are.
            var documents = definition.documents().stream().filter(this::installed).collect(Collectors.toCollection(TreeSet::new));
            int triggers = (int) definition.triggers().stream().filter(trigger -> installed(trigger.document())).count();
            return new Bot(definition.name(), definition.version(), definition.title(), definition.description(), documents,
                    runtime, app, registration == null ? null : registration.principal(), definition.nodes().size(), definition.startRoles(),
                    triggers, definition);
        }).sorted(Comparator.comparing(Bot::name).thenComparing(Bot::version, AutomationBots::compareVersions)).toList();
    }

    /**
     * Bots whose name, title, description or owning app contains {@code search} (any case), and that work on
     * {@code document} when given. Either may be empty.
     */
    public List<Bot> search(String search, String document) {
        String needle = search == null ? "" : search.strip().toLowerCase(Locale.ROOT);
        return all().stream()
                .filter(bot -> needle.isEmpty() || Stream.of(bot.name(), bot.title(), bot.description(), bot.app())
                        .anyMatch(text -> text != null && text.toLowerCase(Locale.ROOT).contains(needle)))
                .filter(bot -> document == null || document.isBlank() || bot.documents().contains(document))
                .toList();
    }

    /** A bot by name and version; without a version, its latest (1.10 after 1.9, and 2 after 1.10). */
    public AutomationDefinition resolve(String name, String version) {
        var versions = all().stream().filter(bot -> bot.name().equals(name)).toList();
        if (versions.isEmpty()) throw new AutomationValidationException("UNKNOWN_WORKFLOW", "No bot named " + name);
        if (version == null || version.isBlank()) return versions.get(versions.size() - 1).definition();
        return versions.stream().filter(bot -> bot.version().equals(version)).findFirst()
                .orElseThrow(() -> new AutomationValidationException("UNKNOWN_WORKFLOW", "Bot " + name + " has no version " + version))
                .definition();
    }

    /** Whether a document type exists here; an uninstalled app's documents are not. */
    public boolean installed(String documentType) {
        var registry = documents.getIfAvailable();
        return registry == null || registry.find(documentType).isPresent();
    }

    private String owningApp(String className) {
        var registry = apps.getIfAvailable();
        if (registry == null) return "";
        return registry.listAll().stream()
                .filter(app -> className.startsWith(app.packageName() + "."))
                .max(Comparator.comparingInt(app -> app.packageName().length()))
                .map(app -> app.appId()).orElse("");
    }

    /** Numbers compare as numbers and the rest as text, part by part. */
    static int compareVersions(String left, String right) {
        String[] a = left.split("(?<=\\d)(?=\\D)|(?<=\\D)(?=\\d)|[.\\-+_]"), b = right.split("(?<=\\d)(?=\\D)|(?<=\\D)(?=\\d)|[.\\-+_]");
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            int compared = a[i].matches("\\d+") && b[i].matches("\\d+")
                    ? new BigInteger(a[i]).compareTo(new BigInteger(b[i])) : a[i].compareTo(b[i]);
            if (compared != 0) return compared;
        }
        return Integer.compare(a.length, b.length);
    }
}
