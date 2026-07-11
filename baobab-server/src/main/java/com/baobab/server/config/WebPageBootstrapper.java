package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
@Order(260)
@Slf4j
public class WebPageBootstrapper implements ApplicationRunner {

    private static final String WEB_PAGE_RESOURCE_PATTERN = "classpath*:/baobab/web-pages/*.webpage.json";

    private final DocumentService<BaobabDocument> documentService;
    private final ObjectMapper objectMapper;
    private final WorkspaceAppResourceLoader appResourceLoader;

    public WebPageBootstrapper(
            DocumentService<BaobabDocument> documentService,
            ObjectMapper objectMapper,
            WorkspaceAppResourceLoader appResourceLoader) {
        this.documentService = documentService;
        this.objectMapper = objectMapper;
        this.appResourceLoader = appResourceLoader;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<JsonNode> seeds = loadWebPageSeeds();
        for (String tenantId : BaobabSecurityService.COMPATIBILITY_SEED_TENANTS) {
            seedWebPages(tenantId, seeds);
        }
    }

    private void seedWebPages(String tenantId, List<JsonNode> seeds) {
        TenantExecution previous = TenantContext.current().orElse(null);
        TenantContext.setCurrent(new TenantExecution(
                tenantId,
                BaobabSecurityService.ADMIN_EMAIL,
                Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER),
                true));
        try {
            for (JsonNode seed : seeds) {
                upsertWebPage(seed, tenantId);
            }
        } finally {
            if (previous != null) {
                TenantContext.setCurrent(previous);
            } else {
                TenantContext.clear();
            }
        }
    }

    private void upsertWebPage(JsonNode seed, String tenantId) {
        String routePath = requiredText(seed, "route_path");
        try {
            Optional<BaobabDocument> existing = documentService.getList(
                    BaobabConstants.Resources.WEB_PAGE,
                    List.of(new FilterCriterion("route_path", SqlFilterOperator.EQ, routePath)),
                    1,
                    0).stream().findFirst();
            GenericDocument page = new GenericDocument();
            page.setResourceType(BaobabConstants.Resources.WEB_PAGE);
            existing.ifPresent(current -> {
                page.setId(current.getId());
                page.setName(current.getName());
            });
            Map<String, Object> payload = new LinkedHashMap<>(objectMapper.convertValue(seed, Map.class));
            documentService.hydrateDocument(BaobabConstants.Resources.WEB_PAGE, page, payload);
            if (existing.isPresent()) {
                documentService.save(page);
            } else {
                documentService.insert(BaobabConstants.Resources.WEB_PAGE, page);
            }
            log.debug("Ensured seeded WebPage {} for tenant {}", routePath, tenantId);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Failed to seed WebPage for route " + routePath, exception);
        }
    }

    private List<JsonNode> loadWebPageSeeds() {
        Map<String, JsonNode> seedsByRoute = new LinkedHashMap<>();
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(WEB_PAGE_RESOURCE_PATTERN);
            for (Resource resource : resources) {
                JsonNode seed = objectMapper.readTree(resource.getInputStream());
                seedsByRoute.put(requiredText(seed, "route_path"), seed);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to load bundled WebPage seeds", exception);
        }
        for (JsonNode seed : appResourceLoader.loadInstalledAppWebPageSeeds()) {
            seedsByRoute.put(requiredText(seed, "route_path"), seed);
        }
        return new ArrayList<>(seedsByRoute.values());
    }

    private String requiredText(JsonNode seed, String fieldname) {
        String value = seed.path(fieldname).asText(null);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("WebPage seed is missing required field " + fieldname);
        }
        return value;
    }
}
