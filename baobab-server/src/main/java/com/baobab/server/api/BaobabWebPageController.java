package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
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
            throw new BaobabNotFoundException("Page", normalizedPath);
        }

        Map<String, Object> fields = documentService.toDocumentMap(BaobabConstants.Resources.WEB_PAGE, page);
        boolean isPublic = Boolean.TRUE.equals(fields.get("is_public"));
        String module = String.valueOf(fields.getOrDefault("module", ""));
        if (publicOnly && !isPublic) {
            throw new BaobabPermissionDeniedException("Not permitted to open this page");
        }
        if (!publicOnly && !securityService.hasModuleAccess(module) && !securityService.hasDocumentReadAccess(BaobabConstants.Resources.WEB_PAGE)) {
            throw new BaobabPermissionDeniedException("Not permitted to open this page");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", page.getName());
        payload.put("title", fields.getOrDefault("title", ""));
        payload.put("module", module);
        payload.put("route_path", fields.getOrDefault("route_path", ""));
        payload.put("enabled", Boolean.TRUE.equals(fields.get("enabled")));
        payload.put("is_public", isPublic);
        payload.put("show_in", "Desk".equals(fields.get("show_in")) ? "Desk" : "Own page");
        payload.put("template", fields.getOrDefault("template", ""));
        payload.put("script", fields.getOrDefault("script", ""));
        payload.put("styles", fields.getOrDefault("styles", ""));
        payload.put("metadata", publicOnly ? Map.of("public", true)
                : securityService.buildRuntimeMetadata(BaobabConstants.Resources.WEB_PAGE));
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

}
