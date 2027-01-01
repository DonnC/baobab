package com.baobab.server.bot;

import com.baobab.core.bot.BaobabBot;
import com.baobab.core.bot.Bot;
import com.baobab.core.bot.BotResource;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.security.TenantContext;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;

/**
 * The bots and bot resources in code. At start-up each workspace gets a Bot record per bot; the fields that come from
 * code (name, label, app, what it does, documents, uses) are rewritten from code, while the settings people choose
 * (state, run as, runs at once, browser) are kept. A save can never change the code's fields.
 */
@Component
class BotCatalog implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(BotCatalog.class);
    private static final Pattern NAME = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    static final List<String> FROM_CODE = List.of("label", "app", "description", "documents", "uses");

    /** A bot in code. */
    record Entry(String name, String label, String help, List<String> documents, List<String> uses, Bot bot, String app) {
    }

    private final ApplicationContext context;
    private final BotRecords records;
    private final BaobabSecurityBootstrapper tenants;
    private final WorkspaceAppResourceLoader apps;
    private Map<String, Entry> bots = Map.of();
    private Map<String, BotResource<?>> resources = Map.of();

    BotCatalog(ApplicationContext context, BotRecords records, BaobabSecurityBootstrapper tenants, WorkspaceAppResourceLoader apps) {
        this.context = context;
        this.records = records;
        this.tenants = tenants;
        this.apps = apps;
    }

    @Override
    public void run(ApplicationArguments args) {
        load();
        for (String tenant : tenants.seededTenants()) {
            TenantContext.runAs(TenantContext.system(tenant), this::register);
        }
    }

    /** Reads the bots and resources from the application context. */
    synchronized void load() {
        Map<String, Entry> found = new LinkedHashMap<>();
        for (Object bean : context.getBeansWithAnnotation(BaobabBot.class).values()) {
            Class<?> type = AopUtils.getTargetClass(bean);
            BaobabBot annotation = AnnotatedElementUtils.findMergedAnnotation(type, BaobabBot.class);
            if (annotation == null) continue;
            if (!(bean instanceof Bot bot)) {
                throw new BaobabConfigurationException(type.getName() + " has @BaobabBot but does not implement Bot.");
            }
            String name = annotation.name();
            if (!NAME.matcher(name).matches() || name.length() > 80) {
                throw new BaobabConfigurationException("Bot name " + name + " in " + type.getName()
                        + ": use lower-case letters, digits and dashes, at most 80 characters.");
            }
            Entry earlier = found.get(name);
            if (earlier != null) {
                throw new BaobabConfigurationException("Two bots are named " + name + ": " + earlier.bot().getClass().getName()
                        + " and " + type.getName() + ".");
            }
            String label = annotation.label().isBlank() ? words(name) : annotation.label();
            found.put(name, new Entry(name, label, annotation.help(), Arrays.asList(annotation.documents()),
                    Arrays.asList(annotation.uses()), bot, appOf(type)));
        }
        Map<String, BotResource<?>> named = new HashMap<>();
        for (BotResource<?> resource : context.getBeansOfType(BotResource.class).values()) {
            if (named.put(resource.name(), resource) != null) {
                throw new BaobabConfigurationException("Two bot resources are named " + resource.name() + ".");
            }
        }
        bots = Map.copyOf(found);
        resources = Map.copyOf(named);
    }

    /** Creates or updates this workspace's Bot records from code. */
    void register() {
        for (Entry entry : bots.values()) {
            Map<String, Object> code = codeValues(entry);
            try {
                Optional<BaobabDocument> stored = records.bot(entry.name());
                if (stored.isEmpty()) {
                    Map<String, Object> values = new LinkedHashMap<>(code);
                    values.put("bot_name", entry.name());
                    records.newBot(values);
                } else if (FROM_CODE.stream().anyMatch(field -> !String.valueOf(code.get(field)).equals(String.valueOf(value(stored.get(), field))))) {
                    records.updateBot(entry.name(), code);
                }
            } catch (RuntimeException failure) {
                log.warn("Could not register bot {}: {}", entry.name(), failure.getMessage());
            }
        }
    }

    Optional<Entry> find(String name) {
        return Optional.ofNullable(bots.get(name));
    }

    Entry require(String name) {
        return find(name).orElseThrow(() -> new BaobabNotFoundException("Bot", name));
    }

    Optional<BotResource<?>> resource(String name) {
        return Optional.ofNullable(resources.get(name));
    }

    /** Bots whose {@code uses} names {@code target}. */
    List<Entry> using(String target) {
        return bots.values().stream().filter(entry -> entry.uses().contains(target)).toList();
    }

    /** The fields that come from code are put back on every save except the catalog's own. */
    @BaobabHook(resource = BotRecords.BOT, event = HookEvent.BEFORE_SAVE)
    public void keepCodeFields(HookContext context) {
        BaobabDocument bot = context.document();
        if (bot == null || context.systemMode()) return;
        Entry entry = bots.get(bot.getName());
        BaobabDocument before = context.oldDocument();
        for (String field : FROM_CODE) {
            Object kept = entry != null ? codeValues(entry).get(field) : before == null ? null : value(before, field);
            bot.getData().put(field, kept);
        }
        Object failures = before == null ? 0 : value(before, "failures_in_a_row");
        bot.getData().put("failures_in_a_row", failures);
    }

    private static Map<String, Object> codeValues(Entry entry) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("label", entry.label());
        values.put("app", entry.app());
        values.put("description", entry.help());
        values.put("documents", String.join(", ", entry.documents()));
        values.put("uses", String.join(", ", entry.uses()));
        return values;
    }

    private static Object value(BaobabDocument document, String field) {
        Object value = document.fieldValue(field);
        return value == null ? "" : value;
    }

    private String appOf(Class<?> type) {
        String best = "";
        String app = "";
        for (var module : apps.configuredAppModules()) {
            BaobabAppManifest manifest = module.manifest();
            String prefix = manifest.packageName() == null ? "" : manifest.packageName().strip() + ".";
            if (!prefix.equals(".") && type.getName().startsWith(prefix) && prefix.length() > best.length()) {
                best = prefix;
                app = manifest.appId();
            }
        }
        return app;
    }

    private static String words(String name) {
        String spaced = name.replace('-', ' ');
        return spaced.substring(0, 1).toUpperCase(Locale.ROOT) + spaced.substring(1);
    }
}
