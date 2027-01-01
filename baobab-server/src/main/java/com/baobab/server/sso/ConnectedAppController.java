package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import com.baobab.core.security.BaobabConnectedApps;
import com.baobab.core.security.TenantContext;
import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.api.AuthorizedDocumentWriter;
import java.util.LinkedHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** What a Connected App's form needs besides saving it. */
@RestController
@RequestMapping("/api/connected-apps")
@RequiredArgsConstructor
class ConnectedAppController {

    private static final String TYPE = BaobabConstants.Resources.CONNECTED_APP;

    private final ConnectedAppService apps;
    private final AuthorizedDocumentWriter writer;
    private final ObjectProvider<AppSignIns> signIns;

    /** The document types an app can be limited to, for the form's Only These Documents. */
    @GetMapping("/document-types")
    List<Map<String, String>> documentTypes() {
        writer.require(TYPE, "WRITE");
        return apps.documentTypeChoices();
    }

    /** The values to enter in the application, examples with them filled in, and what is still missing. */
    @GetMapping("/{name}/setup")
    BaobabConnectedApps.AppSetup setup(@PathVariable String name) {
        writer.require(TYPE, "READ");
        writer.find(TYPE, name).orElseThrow(() -> new BaobabNotFoundException(TYPE, name));
        return apps.setup(name);
    }

    @PostMapping("/{name}/secret")
    ResponseEntity<Map<String, String>> newSecret(@PathVariable String name) {
        AuditExecutionContext.action(AuditFields.CONNECTED_APP_SECRET, AuditCategory.SECURITY);
        writer.require(TYPE, "WRITE");
        Object clientId = writer.find(TYPE, name).orElseThrow(() -> new BaobabNotFoundException(TYPE, name)).fieldValue("client_id");
        String secret = apps.newSecret(name);
        String until = apps.previousSecretUntil(name);
        Map<String, String> body = new LinkedHashMap<>(Map.of("client_id", String.valueOf(clientId), "client_secret", secret));
        if (until != null) body.put("previous_secret_until", String.valueOf(until));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    /** Ends every sign-in and token of the app, for everyone; its secret and what people allowed stay. */
    @PostMapping("/{name}/sign-ins/end")
    Map<String, Integer> endSignIns(@PathVariable String name) {
        AuditExecutionContext.action(AuditFields.AUTH_APP_SIGN_INS_ENDED, AuditCategory.SECURITY);
        writer.require(TYPE, "WRITE");
        writer.find(TYPE, name).orElseThrow(() -> new BaobabNotFoundException(TYPE, name));
        return Map.of("signed_out", apps.endSignIns(name));
    }

    /** The apps the signed-in user allowed or is signed in to. */
    @GetMapping("/mine")
    List<Map<String, String>> mine() {
        AppSignIns known = signIns.getIfAvailable();
        return known == null ? List.of() : known.of(TenantContext.requireTenantId(), user()).stream()
                .map(app -> Map.of("client_id", app.getClientId(), "name", app.getAppName())).toList();
    }

    /** Takes back what the signed-in user allowed an app, which signs them out of it. */
    @DeleteMapping("/mine/{clientId}")
    ResponseEntity<Void> withdraw(@PathVariable String clientId) {
        AppSignIns known = signIns.getIfAvailable();
        ConnectedApp app = known == null ? null : known.of(TenantContext.requireTenantId(), user()).stream()
                .filter(used -> used.getClientId().equals(clientId)).findFirst().orElse(null);
        if (app == null) throw new BaobabNotFoundException(TYPE, clientId);
        known.withdraw(app, user());
        return ResponseEntity.noContent().build();
    }

    private static String user() { return TenantContext.requireCurrent().userId(); }
}
