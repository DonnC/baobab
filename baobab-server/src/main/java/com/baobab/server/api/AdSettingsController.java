package com.baobab.server.api;

import com.baobab.server.auth.AdSettings;
import com.baobab.core.security.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.audit.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/authentication/ad-settings")
public class AdSettingsController {
    private final AdSettings settings;
    private final BaobabSecurityService security;
    private final com.baobab.server.auth.BaobabAuthenticationGateway gateway;
    private final com.baobab.server.auth.PasswordConfirmation confirmation;
    private final com.baobab.server.auth.DirectoryTrust trust;
    public AdSettingsController(AdSettings settings,BaobabSecurityService security,
            com.baobab.server.auth.BaobabAuthenticationGateway gateway,com.baobab.server.auth.PasswordConfirmation confirmation,
            com.baobab.server.auth.DirectoryTrust trust) {
        this.settings=settings;this.security=security;this.gateway=gateway;this.confirmation=confirmation;this.trust=trust;
        trust.apply(settings.running("certificate-name"));
    }

    /**
     * Connects to the address given (or saved) and shows the certificate the directory presents, before anything is
     * trusted: its name, issuer, fingerprint and expiry, whether it is trusted now, and the address to use instead of an
     * IP when its name reaches the same server.
     */
    @PostMapping("/check")
    public ResponseEntity<Map<String,Object>> check(@RequestBody(required=false) Map<String,String> input) {
        require();
        String url=input!=null && input.get("url")!=null && !input.get("url").isBlank()?input.get("url"):settings.saved("url");
        var probe=trust.probe(url);
        String pinned=settings.saved("certificate-name");
        var body=new java.util.LinkedHashMap<String,Object>();
        body.put("host",probe.host());body.put("port",probe.port());
        body.put("certificateName",probe.certificateName());body.put("names",probe.names());
        body.put("issuer",probe.issuer());body.put("fingerprint",probe.fingerprint());body.put("expires",probe.expires().toString());
        boolean matches=probe.names().stream().anyMatch(n->n.equalsIgnoreCase(probe.host())) || probe.host().equalsIgnoreCase(probe.certificateName());
        boolean pinnedMatches=pinned!=null && !pinned.isBlank() && pinned.equalsIgnoreCase(probe.certificateName());
        body.put("issuerTrusted",probe.trusted());
        body.put("nameMatchesAddress",matches);
        // Ready: the certificate is trusted and carries the address's name, or the saved certificate name.
        body.put("ready",probe.trusted() && (matches || pinnedMatches));
        body.put("pinnedName",pinned);
        body.put("suggestedUrl",probe.suggestedUrl());
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(body);
    }
    /**
     * Trusts the directory's certificate issuer for directory connections only, after the person enters their password
     * again. The fingerprint must still match what they were shown. Optionally saves the certificate's name, used to
     * check it when the directory is reached by IP address. Recorded as a security action.
     */
    @PostMapping("/trust")
    public ResponseEntity<Map<String,Object>> trust(@RequestBody Map<String,String> input,
            org.springframework.security.core.Authentication authentication) {
        require();
        AuditExecutionContext.action(AuditFields.AUTHENTICATION_SETTINGS_UPDATE,AuditCategory.SECURITY);
        confirmation.confirm(authentication,input==null?null:input.get("password"));
        String url=input.get("url")!=null && !input.get("url").isBlank()?input.get("url"):settings.saved("url");
        // The lookup password is only ever sent to the directory already configured, never to an address in the request.
        String known=settings.running("url").isBlank()?settings.saved("url"):settings.running("url");
        String host=com.baobab.server.auth.DirectoryTrust.hostOf(url), knownHost=com.baobab.server.auth.DirectoryTrust.hostOf(known);
        boolean sameDirectory=host!=null && host.equalsIgnoreCase(knownHost);
        String trusted=trust.trust(url,input.get("fingerprint"),settings.saved("base"),
                sameDirectory?settings.saved("bind-user"):null,sameDirectory?settings.bindPassword():null);
        // Saved here, not left to a later Save: the certificate's name always (it then works by IP or by name), and the
        // new address when the person chose the certificate's name. Applied at once, like Apply now.
        var changes=new java.util.HashMap<String,String>();
        String name=input.get("certificateName");
        if(name!=null && !name.isBlank()) changes.put("certificate-name",name.trim());
        String address=input.get("address");
        if(address!=null && !address.isBlank()) changes.put("url",address.trim());
        if(!changes.isEmpty()) { settings.save(changes); settings.reload(); gateway.rebuild(); }
        trust.apply(settings.running("certificate-name"));
        var body=new java.util.LinkedHashMap<String,Object>(settings.view());
        body.put("trusted",trusted);
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(body);
    }

    /**
     * Puts the saved settings into use without a restart. The person enters their password again; wrong attempts count
     * towards the sign-in limit, and applying is recorded. People already signed in stay signed in.
     */
    @PostMapping("/apply")
    public ResponseEntity<Map<String,Object>> apply(@RequestBody Map<String,String> input,
            org.springframework.security.core.Authentication authentication) {
        require();
        AuditExecutionContext.action(AuditFields.AUTHENTICATION_SETTINGS_APPLY,AuditCategory.SECURITY);
        confirmation.confirm(authentication,input==null?null:input.get("password"));
        settings.reload();
        trust.apply(settings.running("certificate-name"));
        gateway.rebuild();
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(settings.view());
    }
    public static boolean allowed(AdSettings settings,BaobabSecurityService security) {
        return settings.manageable() && settings.managementTenant().equals(TenantContext.requireTenantId())
            && security.hasDocumentPermission("User",BaobabUserFields.MANAGE_AUTHENTICATION);
    }
    private void require() { if(!allowed(settings,security)) throw new BaobabPermissionDeniedException("Authentication settings are managed by the deployment administrator"); }
    @GetMapping public ResponseEntity<Map<String,Object>> get() { require();return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(settings.view()); }
    @PutMapping public ResponseEntity<Map<String,Object>> save(@RequestBody Map<String,String> input) {
        require();AuditExecutionContext.action(AuditFields.AUTHENTICATION_SETTINGS_UPDATE,AuditCategory.SECURITY);
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(settings.save(input));
    }
}
