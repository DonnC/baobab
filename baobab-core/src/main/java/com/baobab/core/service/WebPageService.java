package com.baobab.core.service;

import com.baobab.core.document.WebPage;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
public class WebPageService extends DocumentService<WebPage> {

    public WebPageService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, WebPage.class);
    }

    @Override
    protected void beforeValidate(WebPage doc) {
        doc.setTitle(requireText(doc.getTitle(), "Title"));
        doc.setModule(requireText(doc.getModule(), "Module").toLowerCase(Locale.ROOT));
        doc.setRoutePath(normalizeRoutePath(doc.getRoutePath()));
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
}
