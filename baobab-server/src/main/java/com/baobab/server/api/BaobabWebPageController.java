package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/web-pages")
public class BaobabWebPageController {

    private final DocumentService<BaobabDocument> documentService;
    private final BaobabSecurityService securityService;

    public BaobabWebPageController(
            DocumentService<BaobabDocument> documentService,
            BaobabSecurityService securityService) {
        this.documentService = documentService;
        this.securityService = securityService;
    }

    @GetMapping("/resolve")
    public ResponseEntity<Map<String, Object>> resolve(@RequestParam("path") String path) {
        return resolveInternal(path, false);
    }

    @GetMapping("/public/resolve")
    public ResponseEntity<Map<String, Object>> resolvePublic(@RequestParam("path") String path) {
        return resolveInternal(path, true);
    }

    private ResponseEntity<Map<String, Object>> resolveInternal(String path, boolean publicOnly) {
        String normalizedPath = normalizePath(path);
        BaobabDocument page = documentService.getList(
                        BaobabConstants.Resources.WEB_PAGE,
                        List.of(
                                new FilterCriterion("route_path", SqlFilterOperator.EQ, normalizedPath),
                                new FilterCriterion("enabled", SqlFilterOperator.EQ, true)),
                        1,
                        0)
                .stream()
                .findFirst()
                .orElse(null);
        if (page == null) {
            return ResponseEntity.notFound().build();
        }

        boolean isPublic = booleanValue(page, "is_public");
        String module = stringValue(page, "module");
        if (publicOnly && !isPublic) {
            return ResponseEntity.status(403).build();
        }
        if (!publicOnly && !securityService.hasModuleAccess(module) && !securityService.hasDocumentReadAccess(BaobabConstants.Resources.WEB_PAGE)) {
            return ResponseEntity.status(403).build();
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", page.getName());
        payload.put("title", stringValue(page, "title"));
        payload.put("module", module);
        payload.put("route_path", stringValue(page, "route_path"));
        payload.put("page_type", stringValue(page, "page_type"));
        payload.put("enabled", booleanValue(page, "enabled"));
        payload.put("is_public", isPublic);
        payload.put("icon", stringValue(page, "icon"));
        payload.put("component_name", stringValue(page, "component_name"));
        payload.put("template", stringValue(page, "template"));
        payload.put("script", stringValue(page, "script"));
        payload.put("styles", stringValue(page, "styles"));
        payload.put("metadata", securityService.buildRuntimeMetadata(BaobabConstants.Resources.WEB_PAGE));
        return ResponseEntity.ok(payload);
    }

    private String normalizePath(String path) {
        if (path == null || path.isBlank()) {
            return "/";
        }
        String normalized = path.trim();
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        if (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private String stringValue(BaobabDocument document, String fieldname) {
        Object value = documentService.toDocumentMap(BaobabConstants.Resources.WEB_PAGE, document).get(fieldname);
        return value == null ? "" : String.valueOf(value);
    }

    private boolean booleanValue(BaobabDocument document, String fieldname) {
        Object value = documentService.toDocumentMap(BaobabConstants.Resources.WEB_PAGE, document).get(fieldname);
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value != null && Boolean.parseBoolean(String.valueOf(value));
    }
}
