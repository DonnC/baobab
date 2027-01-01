package com.baobab.core.service;

import com.baobab.core.document.WebPage;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.List;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;

import static com.baobab.core.utils.BaobabTextUtils.requireText;

@Service
public class WebPageService extends DocumentService<WebPage> {

    private BaobabSecurityService securityService;

    public WebPageService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, WebPage.class);
    }

    @Autowired
    void setSecurityService(@Lazy BaobabSecurityService securityService) {
        this.securityService = securityService;
    }

    @Override
    protected void beforeValidate(WebPage doc) {
        var execution = TenantContext.current().orElseThrow(() ->
                new BaobabPermissionDeniedException("Web Page publishing requires an authenticated execution context."));
        // A page's script runs in every visitor's browser, so writing one takes design rights, not just edit rights.
        boolean mayPublish = execution.systemMode()
                || execution.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                || (securityService != null && securityService.canDesign(BaobabConstants.Resources.WEB_PAGE));
        if (!mayPublish) {
            throw new BaobabPermissionDeniedException("Editing Web Pages needs design rights on Web Page; grant Design on it to a role.");
        }
        doc.setTitle(requireText(doc.getTitle(), "Title"));
        doc.setModule(requireText(doc.getModule(), "Module").toLowerCase(Locale.ROOT));
        doc.setRoutePath(normalizeRoutePath(doc.getRoutePath()));
        doc.setEnabled(doc.getEnabled() == null ? Boolean.TRUE : doc.getEnabled());
        doc.setIsPublic(doc.getIsPublic() == null ? Boolean.FALSE : doc.getIsPublic());
        var collisions = baobabDB.getList(WebPage.class,
                List.of(new FilterCriterion("route_path", SqlFilterOperator.EQ, doc.getRoutePath())), 2, 0);
        if (collisions.stream().anyMatch(existing -> doc.getId() == null || !Objects.equals(existing.getId(), doc.getId()))) {
            throw new BaobabValidationException("Route Path is already used by another Web Page.");
        }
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
                || Set.of("api", "desk", "login", "signup", "files", "actuator", "h2-console", "ws", "baobab-ws", "error", "swagger-ui", "v3")
                .contains(normalized.substring(1).split("/")[0].toLowerCase(Locale.ROOT))) {
            throw new BaobabValidationException("Route Path must use non-reserved URL segments.");
        }
        return normalized;
    }
}
