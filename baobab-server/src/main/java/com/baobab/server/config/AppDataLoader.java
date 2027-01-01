package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.api.BaobabDocumentPayloadNormalizer;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;

/**
 * Loads the records apps ship under {@code baobab/data/}, in every workspace the server seeds:
 *
 * <ul>
 *   <li>{@code seed/*.json}: records the app needs, such as categories or lookup values. Every workspace gets them.
 *   Each has a {@code key}; a key loads once, so a later app version can add records, and records people have edited
 *   or deleted are left alone.</li>
 *   <li>{@code sample/*.json}: records to explore the app with, loaded only when someone asked for them
 *   ({@code baobab app install APP --sample-data}). Like seeds, each key loads once: a later app version adds its new
 *   sample records, and sample records people have edited or deleted are left alone.</li>
 * </ul>
 *
 * <pre>{@code
 * {
 *   "records": [
 *     { "key": "launch", "document": "Project", "values": { "project_name": "Launch", "start_date": { "$days": -7 } } },
 *     { "key": "plan", "document": "Task", "values": { "subject": "Draft the plan", "project": { "$ref": "launch" } } }
 *   ],
 *   "changes": [
 *     { "record": "launch", "values": { "status": "Active", "task": { "$ref": "plan" } } }
 *   ]
 * }
 * }</pre>
 *
 * {@code {"$ref": "key"}} is the id of a record loaded from the app's data ({@code "field"} picks another of its fields,
 * such as {@code name}); {@code {"$days": n}} is the date n days from the day the data loads. Records are saved through
 * the same path as the document API, so naming, validation and the app's hooks all apply, and {@code changes} leave real
 * history. Each load is one transaction: a workspace gets every new record or none, and a refused record is logged and
 * tried again at the next start. What loaded is recorded as an installed-app event, which uninstalling removes.
 */
@Component
@Order(275)
@Slf4j
public class AppDataLoader implements ApplicationRunner {

    private final WorkspaceAppResourceLoader appResourceLoader;
    private final BaobabSecurityBootstrapper securityBootstrapper;
    private final DocumentService<BaobabDocument> documentService;
    private final BaobabDocumentPayloadNormalizer payloadNormalizer;
    private final TransactionTemplate transactions;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public AppDataLoader(
            WorkspaceAppResourceLoader appResourceLoader,
            BaobabSecurityBootstrapper securityBootstrapper,
            DocumentService<BaobabDocument> documentService,
            BaobabDocumentPayloadNormalizer payloadNormalizer,
            PlatformTransactionManager transactionManager,
            ObjectMapper objectMapper) {
        this(appResourceLoader, securityBootstrapper, documentService, payloadNormalizer,
                new TransactionTemplate(transactionManager), objectMapper, Clock.systemDefaultZone());
    }

    AppDataLoader(
            WorkspaceAppResourceLoader appResourceLoader,
            BaobabSecurityBootstrapper securityBootstrapper,
            DocumentService<BaobabDocument> documentService,
            BaobabDocumentPayloadNormalizer payloadNormalizer,
            TransactionTemplate transactions,
            ObjectMapper objectMapper,
            Clock clock) {
        this.appResourceLoader = appResourceLoader;
        this.securityBootstrapper = securityBootstrapper;
        this.documentService = documentService;
        this.payloadNormalizer = payloadNormalizer;
        this.transactions = transactions;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (WorkspaceAppResourceLoader.AppData data : appResourceLoader.loadAppData()) {
            for (String tenantId : securityBootstrapper.seededTenants()) {
                TenantContext.runAs(new TenantExecution(
                        tenantId,
                        BaobabSecurityService.ADMIN_EMAIL,
                        Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER),
                        true), () -> {
                    load(data, Kind.SEED, data.seed(), tenantId);
                    if (data.sampleRequested()) {
                        load(data, Kind.SAMPLE, data.sample(), tenantId);
                    }
                });
            }
        }
    }

    enum Kind {
        SEED("seed-data", BaobabConstants.InstalledAppEvents.SEED_DATA),
        SAMPLE("sample-data", BaobabConstants.InstalledAppEvents.SAMPLE_DATA);

        final String prefix;
        final String eventType;

        Kind(String prefix, String eventType) {
            this.prefix = prefix;
            this.eventType = eventType;
        }
    }

    static String eventKey(Kind kind, String appId, String tenantId) {
        return kind.prefix + ":" + appId + ":" + tenantId;
    }

    private void load(WorkspaceAppResourceLoader.AppData data, Kind kind, SortedMap<String, JsonNode> files, String tenantId) {
        if (files.isEmpty()) {
            return;
        }
        String eventKey = eventKey(kind, data.appId(), tenantId);
        Optional<BaobabDocument> event = documentService.getDocument(BaobabConstants.Resources.INSTALLED_APP_EVENT, eventKey);
        Map<String, Loaded> loaded = event.map(this::loadedRecords).orElseGet(LinkedHashMap::new);
        // Sample records may refer to the app's seed records, which an earlier start may have loaded.
        Map<String, Loaded> seeds = kind == Kind.SAMPLE
                ? documentService.getDocument(BaobabConstants.Resources.INSTALLED_APP_EVENT, eventKey(Kind.SEED, data.appId(), tenantId))
                        .map(this::loadedRecords).orElseGet(LinkedHashMap::new)
                : Map.of();
        try {
            Integer added = transactions.execute(status -> {
                Run run = new Run(kind, loaded, seeds);
                files.forEach(run::apply);
                if (run.added == 0) {
                    return 0;
                }
                recordLoad(data, kind, tenantId, eventKey, event, run.all);
                return run.added;
            });
            if (added != null && added > 0) {
                log.info("App {} {}: {} record(s) added in tenant {}", data.appId(), kind.prefix, added, tenantId);
            }
        } catch (RuntimeException failure) {
            // Nothing was kept; the next start tries again, so a corrected file loads without further steps.
            log.warn("App {} {} was not loaded in tenant {}: {}", data.appId(), kind.prefix, tenantId, failure.getMessage());
        }
    }

    /** A record loaded from app data: its document, id and name, under the key the app gave it. */
    record Loaded(String document, String id, String name) {
    }

    /** One pass over an app's files: loads what is new, and remembers every key for {@code $ref}. */
    private final class Run {
        private final Kind kind;
        private final Map<String, Loaded> all;
        private final Map<String, Loaded> seeds;
        private final Map<String, Map<String, Object>> fresh = new LinkedHashMap<>();
        private final Set<String> addedNow = new LinkedHashSet<>();
        private int added;
        private int unnamed;

        Run(Kind kind, Map<String, Loaded> previous, Map<String, Loaded> seeds) {
            this.kind = kind;
            this.all = new LinkedHashMap<>(previous);
            this.seeds = seeds;
        }

        void apply(String fileName, JsonNode file) {
            for (JsonNode record : file.path("records")) {
                String documentType = required(record, "document", fileName);
                String key = record.path("key").asString("").trim();
                if (key.isEmpty()) {
                    if (kind == Kind.SEED) {
                        throw new IllegalArgumentException(fileName + ": every seed record needs a \"key\", so a later "
                                + "version of the app can tell which records a workspace already has");
                    }
                    key = "#" + fileName + ":" + (++unnamed);
                }
                if (all.containsKey(key)) {
                    continue;
                }
                Map<String, Object> saved = insert(documentType, resolve(record.path("values"), fileName));
                remember(key, documentType, saved);
                added++;
            }
            for (JsonNode change : file.path("changes")) {
                String key = required(change, "record", fileName);
                if (!addedNow.contains(key)) {
                    if (!all.containsKey(key)) {
                        throw new IllegalArgumentException(fileName + ": a change names record \"" + key + "\", which no record has as its key");
                    }
                    continue; // Changes belong with their record's first load; later edits in Desk win.
                }
                Loaded target = all.get(key);
                remember(key, target.document(), update(target, resolve(change.path("values"), fileName)));
            }
        }

        private void remember(String key, String documentType, Map<String, Object> saved) {
            all.put(key, new Loaded(documentType, String.valueOf(saved.get("id")), String.valueOf(saved.get("name"))));
            fresh.put(key, saved);
            addedNow.add(key);
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> resolve(JsonNode values, String fileName) {
            Object resolved = resolveValue(values, fileName);
            return resolved instanceof Map<?, ?> map ? (Map<String, Object>) map : new LinkedHashMap<>();
        }

        private Object resolveValue(JsonNode node, String fileName) {
            if (node.isObject() && node.has("$ref")) {
                return reference(node.path("$ref").asString(""), node.path("field").asString("id"), fileName);
            }
            if (node.isObject() && node.has("$days")) {
                return LocalDate.now(clock).plusDays(node.path("$days").asLong(0)).toString();
            }
            if (node.isObject()) {
                Map<String, Object> map = new LinkedHashMap<>();
                for (Map.Entry<String, JsonNode> field : node.properties()) {
                    map.put(field.getKey(), resolveValue(field.getValue(), fileName));
                }
                return map;
            }
            if (node.isArray()) {
                List<Object> list = new ArrayList<>();
                node.forEach(item -> list.add(resolveValue(item, fileName)));
                return list;
            }
            return objectMapper.convertValue(node, Object.class);
        }

        private Object reference(String key, String field, String fileName) {
            Loaded target = all.containsKey(key) ? all.get(key) : seeds.get(key);
            if (target == null) {
                throw new IllegalArgumentException(fileName + ": {\"$ref\": \"" + key + "\"} names no record loaded before it");
            }
            if ("id".equals(field)) return target.id();
            if ("name".equals(field)) return target.name();
            Map<String, Object> saved = fresh.get(key);
            if (saved == null) {
                saved = documentService.getDocument(target.document(), target.id())
                        .map(document -> documentService.toDocumentMap(target.document(), document))
                        .orElseThrow(() -> new IllegalArgumentException(fileName + ": record \"" + key + "\" no longer exists"));
            }
            return saved.get(field);
        }
    }

    private Map<String, Object> insert(String documentType, Map<String, Object> values) {
        GenericDocument document = new GenericDocument();
        document.setResourceType(documentType);
        documentService.hydrateDocument(documentType, document, payloadNormalizer.normalize(documentType, values, null, null));
        return documentService.toDocumentMap(documentType, documentService.insert(documentType, document));
    }

    private Map<String, Object> update(Loaded target, Map<String, Object> values) {
        BaobabDocument document = documentService.getDocument(target.document(), target.id())
                .orElseThrow(() -> new IllegalStateException(target.document() + " " + target.name() + " disappeared"));
        documentService.hydrateDocument(target.document(), document,
                payloadNormalizer.normalize(target.document(), values, document.getId(), null));
        return documentService.toDocumentMap(target.document(), documentService.save(document));
    }

    private Map<String, Loaded> loadedRecords(BaobabDocument event) {
        Map<String, Loaded> loaded = new LinkedHashMap<>();
        Object state = documentService.toDocumentMap(BaobabConstants.Resources.INSTALLED_APP_EVENT, event).get("current_state");
        try {
            JsonNode node = state instanceof String text ? objectMapper.readTree(text) : objectMapper.valueToTree(state);
            for (JsonNode record : node.path("records")) {
                loaded.put(record.path("key").asString(""), new Loaded(
                        record.path("document").asString(""), record.path("id").asString(""), record.path("name").asString("")));
            }
        } catch (JacksonException failure) {
            throw new IllegalStateException("Cannot read what app data loaded before: " + failure.getMessage(), failure);
        }
        return loaded;
    }

    private void recordLoad(WorkspaceAppResourceLoader.AppData data, Kind kind, String tenantId, String eventKey,
                            Optional<BaobabDocument> existing, Map<String, Loaded> all) {
        List<Map<String, Object>> records = new ArrayList<>();
        all.forEach((key, record) -> records.add(Map.of(
                "key", key, "document", record.document(), "id", record.id(), "name", record.name())));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event_key", eventKey);
        payload.put("app_id", data.appId());
        payload.put("artifact_id", data.artifactId());
        payload.put("event_type", kind.eventType);
        payload.put("source", BaobabConstants.InstalledAppEvents.SOURCE_SERVER_BOOTSTRAP);
        payload.put("current_state", Map.of("tenant", tenantId, "records", records));
        BaobabDocument event = existing.orElseGet(() -> {
            GenericDocument created = new GenericDocument();
            created.setResourceType(BaobabConstants.Resources.INSTALLED_APP_EVENT);
            return created;
        });
        documentService.hydrateDocument(BaobabConstants.Resources.INSTALLED_APP_EVENT, event, payload);
        if (existing.isPresent()) {
            documentService.save(event);
        } else {
            documentService.insert(BaobabConstants.Resources.INSTALLED_APP_EVENT, event);
        }
    }

    private static String required(JsonNode node, String field, String fileName) {
        String value = node.path(field).asString("").trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException(fileName + ": an entry has no \"" + field + "\"");
        }
        return value;
    }
}
