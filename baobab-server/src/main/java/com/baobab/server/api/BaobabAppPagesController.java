package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.module.AppsTurnedOff;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.portal.PortalRegistry;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The pages an app offers besides its documents: enabled web pages and hosted portals. Desk lists them on the
 * module page. Anyone who may open the module may open its pages, as the web page resolver already allows.
 */
@RestController
@RequestMapping("/api/system/apps")
public class BaobabAppPagesController {

    private static final int MAX_PAGES = 50;

    private final DocumentService<BaobabDocument> documentService;
    private final BaobabSecurityService securityService;
    private final PortalRegistry portalRegistry;

    public BaobabAppPagesController(
            DocumentService<BaobabDocument> documentService,
            BaobabSecurityService securityService,
            PortalRegistry portalRegistry) {
        this.documentService = documentService;
        this.securityService = securityService;
        this.portalRegistry = portalRegistry;
    }

    @GetMapping("/{appId}/pages")
    public ResponseEntity<Map<String, Object>> pages(@PathVariable String appId) {
        if (!securityService.hasModuleAccess(appId)
                && !securityService.hasDocumentReadAccess(BaobabConstants.Resources.WEB_PAGE)) {
            throw new BaobabPermissionDeniedException(AppsTurnedOff.app(appId)
                    ? AppsTurnedOff.refusal(appId) : "Not permitted to open " + appId);
        }
        List<Map<String, Object>> webPages = documentService.getList(
                        BaobabConstants.Resources.WEB_PAGE,
                        List.of(new FilterCriterion("module", SqlFilterOperator.EQ, appId),
                                new FilterCriterion("enabled", SqlFilterOperator.EQ, true)),
                        MAX_PAGES,
                        0)
                .stream()
                .map(page -> documentService.toDocumentMap(BaobabConstants.Resources.WEB_PAGE, page))
                .map(fields -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("title", fields.getOrDefault("title", ""));
                    entry.put("route_path", fields.getOrDefault("route_path", ""));
                    return entry;
                })
                .sorted(Comparator.comparing(entry -> String.valueOf(entry.get("title"))))
                .toList();
        List<Map<String, Object>> portals = portalRegistry.portals().stream()
                .filter(portal -> appId.equals(portal.appId()))
                .map(portal -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("id", portal.id());
                    entry.put("title", title(portal.id()));
                    // The server's own address: Desk may be served from elsewhere, such as its dev server.
                    entry.put("url", ServletUriComponentsBuilder.fromCurrentContextPath().path(portal.prefix() + "/").toUriString());
                    return entry;
                })
                .toList();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("web_pages", webPages);
        payload.put("portals", portals);
        return ResponseEntity.ok(payload);
    }

    /** "operations" or "field-service" as a heading: the portal manifest names portals by id only. */
    private static String title(String id) {
        StringBuilder title = new StringBuilder();
        for (String word : id.split("-")) {
            if (word.isEmpty()) continue;
            if (!title.isEmpty()) title.append(' ');
            title.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return title.toString();
    }
}
