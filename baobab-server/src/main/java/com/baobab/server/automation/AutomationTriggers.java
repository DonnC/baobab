package com.baobab.server.automation;

import com.baobab.core.automation.AutomationDefinition;
import com.baobab.core.automation.AutomationEngine;
import com.baobab.core.automation.AutomationIngressAdapter;
import com.baobab.core.automation.AutomationSubmitter;
import com.baobab.core.automation.JdbcAutomationStore;
import com.baobab.core.automation.RunOrigin;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Document;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Starts bots without anyone asking: when a document is saved, on a polling schedule, or from an ingress adapter.
 *
 * <p>Every source writes to the automation inbox. A document trigger writes in the save's own transaction, so a run
 * is requested exactly when the save commits and never when it rolls back, and a broken bot definition can never
 * fail someone's save. The dispatcher turns inbox entries into runs.
 */
@Component
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class AutomationTriggers {
    private static final Logger log = LoggerFactory.getLogger(AutomationTriggers.class);
    private static final Duration TRIGGER_CACHE = Duration.ofSeconds(10);
    private static final int INBOX_BATCH = 100;
    private static final int INBOX_ATTEMPTS = 10;

    private record Watch(AutomationDefinition bot, int index, AutomationDefinition.Trigger trigger) {
        String key() { return bot.name() + "@" + bot.version() + "#" + index; }
    }
    private record Cached(Instant until, long generation, List<Watch> watches) {}

    private final JdbcAutomationStore store;
    private final AutomationEngine engine;
    private final AutomationBots bots;
    private final AutomationCatalog catalog;
    private final DocumentService<BaobabDocument> documents;
    private final ObjectProvider<BaobabSecurityBootstrapper> security;
    private final ObjectProvider<AutomationIngressAdapter> adapters;
    private final Map<String, Cached> watchesByTenant = new ConcurrentHashMap<>();
    private final List<AutomationIngressAdapter> started = new ArrayList<>();

    public AutomationTriggers(JdbcAutomationStore store, AutomationEngine engine, AutomationBots bots, AutomationCatalog catalog,
                              DocumentService<BaobabDocument> documents,
                              HookManager hooks, ObjectProvider<BaobabSecurityBootstrapper> security, ObjectProvider<AutomationIngressAdapter> adapters) {
        this.store = store;
        this.engine = engine;
        this.bots = bots;
        this.catalog = catalog;
        this.documents = documents;
        this.security = security;
        this.adapters = adapters;
        hooks.registerSystemHook(HookEvent.AFTER_SAVE, this::onSave);
    }

    // ------------------------------------------------------------- document saves

    private void onSave(Document saved, HookContext context) {
        String type = context.documentType();
        String tenant = context.tenantId() != null ? context.tenantId() : TenantContext.current().map(TenantExecution::tenantId).orElse(null);
        if (tenant == null || type == null || type.startsWith("Automation") || !(saved instanceof BaobabDocument document)) return;
        try {
            enqueueMatches(tenant, type, document, context);
        } catch (DataAccessException failure) {
            throw failure; // The save and its trigger commit together, or neither does.
        } catch (RuntimeException failure) {
            // A bot's definition must never stop someone saving their work.
            log.warn("Automation triggers for {} skipped ({})", type, failure.getMessage());
        }
    }

    private void enqueueMatches(String tenant, String type, BaobabDocument document, HookContext context) {
        String event = context.oldDocument() == null ? "insert" : "update";
        for (var watch : watches(tenant)) {
            var trigger = watch.trigger();
            if (!trigger.on().equals("document") || !trigger.document().equals(type) || !trigger.events().contains(event)) continue;
            // Start once when the document comes to match, not on every later save that still matches.
            if (!matches(document, trigger.when()) || event.equals("update") && matches(context.oldDocument(), trigger.when())) continue;
            var input = new LinkedHashMap<String, Object>();
            input.put("documentType", type);
            input.put("name", document.getName());
            input.put("event", event);
            store.enqueue(tenant, context.userId(), "document:" + type, watch.bot().name(), watch.bot().version(),
                    "document:" + type + ":" + document.getId() + ":" + document.getVersion(), input,
                    RunOrigin.reference(type, String.valueOf(document.getId())));
        }
    }

    private static boolean matches(BaobabDocument document, Map<String, String> when) {
        if (document == null) return false;
        for (var condition : when.entrySet()) {
            Object value = document.fieldValue(condition.getKey());
            if (value == null || !String.valueOf(value).equals(condition.getValue())) return false;
        }
        return true;
    }

    /** This tenant's triggers, refreshed every few seconds like the bot catalogue they come from. */
    private List<Watch> watches(String tenant) {
        var cached = watchesByTenant.get(tenant);
        // Rebuilt at once after a bot is published on this server; other servers within the catalogue's cache time.
        if (cached != null && cached.until().isAfter(Instant.now()) && cached.generation() == catalog.generation()) return cached.watches();
        long generation = catalog.generation();
        var watches = new ArrayList<Watch>();
        for (var bot : bots.all())
            for (int i = 0; i < bot.definition().triggers().size(); i++) {
                var trigger = bot.definition().triggers().get(i);
                // Watching a document type that is not installed would only fail on every pass.
                if (bots.installed(trigger.document())) watches.add(new Watch(bot.definition(), i, trigger));
            }
        watchesByTenant.put(tenant, new Cached(Instant.now().plus(TRIGGER_CACHE), generation, List.copyOf(watches)));
        return watches;
    }

    // --------------------------------------------------------------- dispatcher pass

    /** One dispatcher pass: run due polls, then turn inbox entries into runs. */
    public void tick() {
        poll();
        drainInbox();
    }

    private void poll() {
        var bootstrapper = security.getIfAvailable();
        List<String> tenants = bootstrapper == null ? List.of("default") : bootstrapper.seededTenants();
        for (String tenant : tenants) {
            TenantContext.runAs(TenantContext.system(tenant), () -> {
                for (var watch : watches(tenant)) {
                    var trigger = watch.trigger();
                    if (!trigger.on().equals("poll") || trigger.tenant() != null && !trigger.tenant().equals(tenant)) continue;
                    try {
                        if (!store.claimPoll(tenant, watch.key(), trigger.everySeconds())) continue;
                        var filters = trigger.when().entrySet().stream()
                                .map(c -> new FilterCriterion(c.getKey(), SqlFilterOperator.EQ, c.getValue())).toList();
                        for (var document : documents.getList(trigger.document(), filters, trigger.limit(), 0)) {
                            var input = Map.<String, Object>of("documentType", trigger.document(), "name", document.getName(), "event", "poll");
                            store.enqueue(tenant, TenantContext.requireCurrent().userId(), "poll:" + trigger.document(), watch.bot().name(),
                                    watch.bot().version(), "poll:" + trigger.document() + ":" + document.getId() + ":" + document.getVersion(),
                                    input, RunOrigin.reference(trigger.document(), String.valueOf(document.getId())));
                        }
                    } catch (RuntimeException failure) {
                        log.warn("Automation poll {} skipped ({})", watch.key(), failure.getMessage());
                    }
                }
            });
        }
    }

    private void drainInbox() {
        for (var entry : store.inbox(INBOX_BATCH)) {
            if (entry.attempts() >= INBOX_ATTEMPTS) continue;
            var identity = new TenantExecution(entry.tenant(), entry.actor(), Set.of(), false);
            try {
                String runId = TenantContext.callAs(identity, () -> {
                    var bot = bots.resolve(entry.workflow(), entry.version());
                    var origin = new RunOrigin(entry.parentRun(), entry.referenceType(), entry.referenceId());
                    return engine.submit(bot, entry.instanceKey(), entry.input(), origin).id;
                });
                store.inboxAccepted(entry.id(), runId);
            } catch (RuntimeException failure) {
                store.inboxFailed(entry.id(), entry.attempts(), Objects.toString(failure.getMessage(), failure.getClass().getSimpleName()));
            }
        }
    }

    // ------------------------------------------------------------------- ingress

    private AutomationSubmitter submitterFor(AutomationIngressAdapter adapter) {
        return (tenant, actor, bot, version, key, input, origin) -> {
            if (tenant == null || tenant.isBlank() || actor == null || actor.isBlank() || bot == null || bot.isBlank())
                throw new IllegalArgumentException("A submission needs a tenant, an actor and a bot");
            return store.atomic(() -> store.enqueue(tenant, actor, "ingress:" + adapter.name(), bot, version, key, input, origin));
        };
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void startAdapters() {
        adapters.orderedStream().forEach(adapter -> {
            try {
                adapter.start(submitterFor(adapter));
                started.add(adapter);
                log.info("Automation ingress {} started", adapter.name());
            } catch (RuntimeException failure) {
                log.warn("Automation ingress {} did not start ({})", adapter.name(), failure.getMessage());
            }
        });
    }

    @PreDestroy
    public synchronized void stopAdapters() {
        for (var adapter : started) {
            try {
                adapter.stop();
            } catch (RuntimeException failure) {
                log.warn("Automation ingress {} did not stop cleanly ({})", adapter.name(), failure.getMessage());
            }
        }
        started.clear();
    }
}
