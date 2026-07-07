package com.baobab.core.service;

import com.baobab.core.document.WebPage;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Set;

@Service
public class WebPageService extends DocumentService<WebPage> {

    private static final Set<String> ALLOWED_PAGE_TYPES = Set.of("Angular", "Dashboard", "Portal", "Static");

    public WebPageService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, WebPage.class);
    }

    @Override
    protected void beforeValidate(WebPage doc) {
        doc.setTitle(requireText(doc.getTitle(), "Title"));
        doc.setModule(requireText(doc.getModule(), "Module").toLowerCase(Locale.ROOT));
        doc.setRoutePath(normalizeRoutePath(doc.getRoutePath()));
        doc.setPageType(normalizePageType(doc.getPageType()));
        doc.setEnabled(doc.getEnabled() == null ? Boolean.TRUE : doc.getEnabled());
        doc.setIsPublic(doc.getIsPublic() == null ? Boolean.FALSE : doc.getIsPublic());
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
        return normalized;
    }

    private String normalizePageType(String pageType) {
        String normalized = pageType == null || pageType.isBlank() ? "Angular" : pageType.trim();
        for (String candidate : ALLOWED_PAGE_TYPES) {
            if (candidate.equalsIgnoreCase(normalized)) {
                return candidate;
            }
        }
        throw new BaobabValidationException("Unsupported Web Page type: " + normalized);
    }
}
