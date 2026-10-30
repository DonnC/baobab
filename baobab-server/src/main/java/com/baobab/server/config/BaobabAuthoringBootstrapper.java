package com.baobab.server.config;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.server.authoring.BaobabDocumentAuthoringRequest;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import com.baobab.server.authoring.BaobabVantSchemaSynthesizer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/**
 * Seeds bundled Baobab documents with renderable Vant authoring schemas.
 */
@Component
@Order(120)
@Slf4j
public class BaobabAuthoringBootstrapper implements ApplicationRunner {

    private final BResourceRegistry resourceRegistry;
    private final BaobabDocumentAuthoringService authoringService;
    private final BaobabVantSchemaSynthesizer vantSchemaSynthesizer;

    public BaobabAuthoringBootstrapper(
            BResourceRegistry resourceRegistry,
            BaobabDocumentAuthoringService authoringService,
            BaobabVantSchemaSynthesizer vantSchemaSynthesizer) {
        this.resourceRegistry = resourceRegistry;
        this.authoringService = authoringService;
        this.vantSchemaSynthesizer = vantSchemaSynthesizer;
    }

    @Override
    public void run(ApplicationArguments args) {
        bootstrapBundledAuthoring();
    }

    public void bootstrapBundledAuthoring() {
        List<BResourceDefinition> definitions = resourceRegistry.listAll().stream()
                .sorted(Comparator.comparing(BResourceDefinition::resourceName))
                .toList();

        int seeded = 0;
        for (BResourceDefinition definition : definitions) {
            if (authoringService.find(definition.resourceName()).isPresent()) {
                continue;
            }
            authoringService.seedBundled(
                    definition.resourceName(),
                    new BaobabDocumentAuthoringRequest(
                            vantSchemaSynthesizer.synthesize(definition),
                            null,
                            null));
            seeded++;
        }
        log.info("Bootstrapped {} bundled document authoring schemas", seeded);
    }
}
