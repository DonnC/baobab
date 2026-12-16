package com.baobab.server.sso;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.api.AuthorizedDocumentWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** What a Connected App's form needs besides saving it. */
@RestController
@RequestMapping("/api/connected-apps")
@RequiredArgsConstructor
class ConnectedAppController {

    private static final String TYPE = BaobabConstants.Resources.CONNECTED_APP;

    private final ConnectedAppService apps;
    private final AuthorizedDocumentWriter writer;
    private final SsoProperties settings;

    @GetMapping("/options")
    Map<String, Object> options() {
        writer.require(TYPE, "READ");
        return Map.of("enabled", settings.enabled(), "issuer", settings.issuer());
    }

    @PostMapping("/{name}/secret")
    ResponseEntity<Map<String, String>> newSecret(@PathVariable String name) {
        AuditExecutionContext.action(AuditFields.CONNECTED_APP_SECRET, AuditCategory.SECURITY);
        writer.require(TYPE, "WRITE");
        Object clientId = writer.find(TYPE, name).orElseThrow(() -> new BaobabNotFoundException(TYPE, name)).fieldValue("client_id");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("client_id", String.valueOf(clientId), "client_secret", apps.newSecret(name)));
    }
}
