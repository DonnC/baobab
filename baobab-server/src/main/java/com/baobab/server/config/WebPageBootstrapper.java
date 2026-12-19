package com.baobab.server.config;

import tools.jackson.core.JacksonException;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
        TenantContext.runAs(new TenantExecution(
                tenantId,
                BaobabSecurityService.ADMIN_EMAIL,
                Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER),
                true), () -> {
            for (JsonNode seed : seeds) {
                upsertWebPage(seed, tenantId);
            }
        });
    }

    /** The content people edit; its fingerprint tells a later version whether a copy is untouched. */
    private static final List<String> SHIPPED_FIELDS = List.of("title", "template", "script", "styles");
    static final String SHIPPED_FINGERPRINT = "shipped_fingerprint";

    /**
     * Adds a shipped page, or updates a copy nobody changed to the shipped version, as shipped client scripts are. A
     * copy edited in Desk is kept and the newer version is logged. A copy from before fingerprints counts as untouched
     * while it was never saved after it was added.
     */
    private void upsertWebPage(JsonNode seed, String tenantId) {
        String routePath = requiredText(seed, "route_path");
        try {
            Optional<BaobabDocument> existing = documentService.getList(
                    BaobabConstants.Resources.WEB_PAGE,
                    List.of(new FilterCriterion("route_path", SqlFilterOperator.EQ, routePath)),
                    1,
                    0).stream().findFirst();
            Map<String, Object> payload = new LinkedHashMap<>(objectMapper.convertValue(seed, Map.class));
            String shipped = fingerprint(payload);
            payload.put(SHIPPED_FINGERPRINT, shipped);
            if (existing.isEmpty()) {
                GenericDocument page = new GenericDocument();
                page.setResourceType(BaobabConstants.Resources.WEB_PAGE);
                documentService.hydrateDocument(BaobabConstants.Resources.WEB_PAGE, page, payload);
                documentService.insert(BaobabConstants.Resources.WEB_PAGE, page);
                log.debug("Added WebPage {} for tenant {}", routePath, tenantId);
                return;
            }
            BaobabDocument page = documentService.getDocument(BaobabConstants.Resources.WEB_PAGE, existing.get().getName())
                    .orElse(existing.get());
            Map<String, Object> current = documentService.toDocumentMap(BaobabConstants.Resources.WEB_PAGE, page);
            // From the record: the form leaves this field out, so the map above does not have it.
            Object lastShipped = page.fieldValue(SHIPPED_FINGERPRINT);
            if (shipped.equals(lastShipped)) return;
            boolean untouched = lastShipped == null
                    ? page.getVersion() == null || page.getVersion() == 0L
                    : fingerprint(current).equals(lastShipped);
            if (!untouched) {
                log.info("A newer version of WebPage {} ships, but tenant {} edited its copy; the edited one is kept", routePath, tenantId);
                return;
            }
            payload.remove("route_path");
            documentService.hydrateDocument(BaobabConstants.Resources.WEB_PAGE, page, payload);
            documentService.save(page);
            log.info("WebPage {} updated to its shipped version in tenant {}", routePath, tenantId);
        } catch (IllegalArgumentException | JacksonException exception) {
            throw new IllegalStateException("Failed to seed WebPage for route " + routePath, exception);
        }
    }

    private static String fingerprint(Map<String, Object> page) {
        StringBuilder content = new StringBuilder();
        for (String field : SHIPPED_FIELDS) {
            Object value = page.get(field);
            content.append(field).append('=').append(value == null ? "" : value.toString().replace("\r\n", "\n")).append('\u0000');
        }
        return AppClientScriptBootstrapper.fingerprint(content.toString());
    }

    private List<JsonNode> loadWebPageSeeds() {
        Map<String, JsonNode> seedsByRoute = new LinkedHashMap<>();
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(WEB_PAGE_RESOURCE_PATTERN);
            for (Resource resource : resources) {
                JsonNode seed = objectMapper.readTree(resource.getInputStream());
                seedsByRoute.put(requiredText(seed, "route_path"), seed);
            }
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("Failed to load bundled WebPage seeds", exception);
        }
        for (JsonNode seed : appResourceLoader.loadInstalledAppWebPageSeeds()) {
            seedsByRoute.put(requiredText(seed, "route_path"), seed);
        }
        return new ArrayList<>(seedsByRoute.values());
    }

    private String requiredText(JsonNode seed, String fieldname) {
        String value = seed.path(fieldname).asString(null);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("WebPage seed is missing required field " + fieldname);
        }
        return value;
    }
}
