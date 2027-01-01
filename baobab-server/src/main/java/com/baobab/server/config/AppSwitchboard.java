package com.baobab.server.config;

import com.baobab.core.siteevent.BaobabOnSiteEvent;
import com.baobab.core.siteevent.SiteEvent;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.AppsTurnedOff;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.security.TenantContext;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps {@link AppsTurnedOff} current, so an app turns off and on without a restart. Every installed app is loaded,
 * on or off; this says which are off. At start it reads {@code .baobab/installed-apps.json}; a switch on this server
 * applies at once; and every {@code baobab.apps.refresh-interval} (30 seconds) it reads the Installed App records,
 * which every server of a site shares, so the others follow within that time. With Redis the switch is also sent as
 * the site event {@value #TOPIC}, so the other servers follow at once; the regular read catches a missed message.
 */
@Component
@Order(0)
public class AppSwitchboard implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AppSwitchboard.class);
    /** Site event sent after an app is turned off or on: carries the app id only. */
    public static final String TOPIC = "baobab.app-switched";

    private final WorkspaceAppResourceLoader apps;
    private final BResourceRegistry registry;
    private final BaobabDB database;
    private final BaobabWorkspaceLocator workspace;
    private final ObjectProvider<InstalledAppStatePersistenceBootstrapper> records;
    /** When this server last read installed-apps.json, to notice a change made there, such as by baobab app disable. */
    private volatile long fileSeen;
    /** The installed apps, read at start; installing or removing an app restarts Baobab. */
    private volatile Set<String> installed = Set.of();

    public AppSwitchboard(WorkspaceAppResourceLoader apps, BResourceRegistry registry, BaobabDB database,
                          BaobabWorkspaceLocator workspace,
                          ObjectProvider<InstalledAppStatePersistenceBootstrapper> records) {
        this.apps = apps;
        this.registry = registry;
        this.database = database;
        this.workspace = workspace;
        this.records = records;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        fileSeen = modified();
        Set<String> ids = new HashSet<>();
        for (var app : apps.configuredAppModules()) if (app.entry().installed()) ids.add(app.manifest().appId());
        installed = Set.copyOf(ids);
        apply(offInFile());
    }

    private Set<String> offInFile() {
        Set<String> off = new HashSet<>();
        for (var app : apps.configuredAppModules()) {
            if (app.entry().installed() && !app.entry().enabled()) off.add(app.manifest().appId());
        }
        return off;
    }

    private long modified() {
        try {
            return Files.getLastModifiedTime(workspace.installedAppsStatePath()).toMillis();
        } catch (IOException | RuntimeException missing) {
            return 0;
        }
    }

    /** Called by the switch on this server, at once. */
    public void turned(String appId, boolean on) {
        fileSeen = modified();
        Set<String> off = new HashSet<>(AppsTurnedOff.current().apps());
        if (on) off.remove(appId); else off.add(appId);
        apply(off);
    }

    /** Tells the other servers, once the switch is recorded, to read the Installed App records now. */
    public void announce(String appId, com.baobab.core.siteevent.@Nullable BaobabSiteEvents events) {
        if (events == null || !events.sharedBetweenServers()) return;
        try {
            events.publishSiteWide(TOPIC, Map.of("app", appId));
        } catch (RuntimeException failure) {
            log.warn("Could not tell the other servers at once that {} was switched; they follow within the refresh interval: {}",
                    appId, failure.getMessage());
        }
    }

    @BaobabOnSiteEvent(TOPIC)
    void switchedElsewhere(SiteEvent event) {
        if (!event.fromHere()) refresh();
    }

    @Scheduled(fixedDelayString = "${baobab.apps.refresh-interval:30000}",
            initialDelayString = "${baobab.apps.refresh-interval:30000}")
    public void refresh() {
        if (installed.isEmpty()) return;
        long now = modified();
        if (now != fileSeen) {
            // installed-apps.json changed outside this server, such as by baobab app disable: it wins, and is recorded.
            fileSeen = now;
            try {
                Set<String> off = offInFile();
                TenantContext.runAs(TenantContext.system(BaobabConstants.DEFAULT_TENANT), () -> {
                    for (var app : apps.configuredAppModules()) {
                        if (app.entry().installed()) records.getObject().record(app, BaobabConstants.InstalledAppEvents.SOURCE_CLI);
                    }
                });
                apply(off);
                return;
            } catch (RuntimeException failure) {
                log.warn("Could not apply the change to installed-apps.json: {}", failure.getMessage());
            }
        }
        try {
            BResourceDefinition definition = registry.find(BaobabConstants.Resources.INSTALLED_APP).orElse(null);
            if (definition == null) return;
            List<Map<String, Object>> rows = TenantContext.callAs(TenantContext.system(BaobabConstants.DEFAULT_TENANT),
                    () -> database.getProjectedList(definition, List.of(), ListOrder.ascending("name"),
                            List.of("name", "enabled"), 1000, 0));
            Set<String> off = new HashSet<>();
            for (Map<String, Object> row : rows) {
                String app = String.valueOf(row.get("name"));
                if (installed.contains(app) && !truthy(row.get("enabled"))) off.add(app);
            }
            if (!off.equals(AppsTurnedOff.current().apps())) apply(off);
        } catch (RuntimeException failure) {
            log.warn("Could not read which apps are turned off; keeping the last known: {}", failure.getMessage());
        }
    }

    private void apply(Set<String> off) {
        Set<String> documents = new HashSet<>();
        Map<String, String> packages = new HashMap<>();
        Map<String, String> labels = new HashMap<>();
        if (!off.isEmpty()) {
            for (var app : apps.configuredAppModules()) {
                BaobabAppManifest manifest = app.manifest();
                if (!off.contains(manifest.appId())) continue;
                if (manifest.packageName() != null && !manifest.packageName().isBlank()) {
                    packages.put(manifest.appId(), manifest.packageName().strip() + ".");
                }
                labels.put(manifest.appId(), manifest.appLabel() == null || manifest.appLabel().isBlank()
                        ? manifest.appId() : manifest.appLabel());
            }
            for (BResourceDefinition definition : registry.listAll()) {
                if (definition.module() != null && off.stream().anyMatch(app -> app.equalsIgnoreCase(definition.module()))) {
                    documents.add(definition.resourceName());
                }
            }
        }
        AppsTurnedOff.set(new AppsTurnedOff.State(off, documents, packages, labels));
        if (!off.isEmpty()) log.info("Apps turned off: {}", String.join(", ", off));
    }

    private static boolean truthy(Object value) {
        return value instanceof Boolean flag ? flag : value instanceof Number number ? number.intValue() != 0
                : "true".equalsIgnoreCase(String.valueOf(value)) || "1".equals(String.valueOf(value));
    }
}
