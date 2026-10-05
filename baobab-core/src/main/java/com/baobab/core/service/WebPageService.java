package com.baobab.core.service;

import com.baobab.core.document.WebPage;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.List;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;

@Service
public class WebPageService extends DocumentService<WebPage> {

    public WebPageService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, WebPage.class);
    }

    @Override
    protected void beforeValidate(WebPage doc) {
        var execution = TenantContext.current().orElseThrow(() ->
                new BaobabPermissionDeniedException("Web Page publishing requires an authenticated execution context."));
        if (!execution.systemMode() && !execution.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                && !execution.roles().contains("Web Page Publisher")) {
            throw new BaobabPermissionDeniedException("Editing executable Web Pages requires System Manager or Web Page Publisher.");
        }
        doc.setTitle(requireText(doc.getTitle(), "Title"));
        doc.setModule(requireText(doc.getModule(), "Module").toLowerCase(Locale.ROOT));
        doc.setRoutePath(normalizeRoutePath(doc.getRoutePath()));
        doc.setEnabled(doc.getEnabled() == null ? Boolean.TRUE : doc.getEnabled());
        doc.setIsPublic(doc.getIsPublic() == null ? Boolean.FALSE : doc.getIsPublic());
        var collisions = baobabDB.getList(WebPage.class,
                List.of(new FilterCriterion("route_path", SqlFilterOperator.EQ, doc.getRoutePath())), 2, 0);
        if (collisions.stream().anyMatch(existing -> doc.getId() == null || !java.util.Objects.equals(existing.getId(), doc.getId()))) {
            throw new BaobabValidationException("Route Path is already used by another Web Page.");
        }
    }

    private String requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new BaobabValidationException(label + " is required.");
        }
        return value.trim();
    }

    private String normalizeRoutePath(String routePath) {
        String normalized = requireText(routePath, "Route Path");
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        if (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (!normalized.matches("/[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*")
                || java.util.Set.of("api", "desk", "login", "signup", "files", "actuator", "h2-console", "ws", "baobab-ws", "error", "swagger-ui", "v3")
                .contains(normalized.substring(1).split("/")[0].toLowerCase(Locale.ROOT))) {
            throw new BaobabValidationException("Route Path must use non-reserved URL segments.");
        }
        return normalized;
    }
}
