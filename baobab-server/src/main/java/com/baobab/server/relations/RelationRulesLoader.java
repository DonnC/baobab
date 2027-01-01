package com.baobab.server.relations;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabRelationRules;
import com.baobab.core.security.RelationRule;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reads every app's {@code baobab/relations/*.relations.json} at start: apps built into the server first, then
 * installed app folders, where a file of the same name wins. A mistake in a file stops the start with every problem
 * named, so a relation is never quietly missing.
 */
@Slf4j
@Component
@Order(5)
public class RelationRulesLoader implements ApplicationRunner {
    static final String PATTERN = "classpath*:/baobab/relations/*.relations.json";

    private final BaobabRelationRules rules;
    private final WorkspaceAppResourceLoader appResources;
    private final BResourceRegistry registry;
    private final ObjectMapper mapper;

    public RelationRulesLoader(BaobabRelationRules rules, WorkspaceAppResourceLoader appResources, BResourceRegistry registry, ObjectMapper mapper) {
        this.rules = rules;
        this.appResources = appResources;
        this.registry = registry;
        this.mapper = mapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        load();
    }

    /** Reads the files again, such as after an app is installed. */
    public void load() {
        Map<String, WorkspaceAppResourceLoader.AppRoleFile> files = new LinkedHashMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(PATTERN)) {
                String fileName = resource.getFilename() == null ? "" : resource.getFilename();
                files.put(fileName, new WorkspaceAppResourceLoader.AppRoleFile("classpath", fileName, mapper.readTree(resource.getInputStream())));
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to read relation files", exception);
        }
        for (WorkspaceAppResourceLoader.AppRoleFile file : appResources.loadInstalledAppRelations()) files.put(file.fileName(), file);
        Map<String, Map<String, RelationRule>> byDocument = new LinkedHashMap<>();
        for (WorkspaceAppResourceLoader.AppRoleFile file : files.values()) {
            BaobabRelationRules.Parsed parsed = BaobabRelationRules.parse(file.role(), file.appId() + "/" + file.fileName());
            if (byDocument.containsKey(parsed.document()))
                throw new IllegalStateException("Document " + parsed.document() + " has two relation files. Keep its relations in one.");
            if (registry.find(parsed.document()).isEmpty())
                log.warn("Relations {}/{} are for {}, which is not installed; they apply once it is.", file.appId(), file.fileName(), parsed.document());
            byDocument.put(parsed.document(), parsed.relations());
        }
        rules.replace(byDocument);
        if (!byDocument.isEmpty()) log.info("Relations: {}", byDocument.entrySet().stream()
                .map(entry -> entry.getKey() + " " + entry.getValue().keySet()).toList());
    }
}
