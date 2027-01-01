package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.*;
import com.baobab.core.security.*;
import com.baobab.core.audit.*;
import com.baobab.core.service.DocumentService;
import com.baobab.server.auth.*;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/users")
public class UserManagementController {
    private final BaobabAuthenticationGateway gateway;
    private final IdentityLifecycleService lifecycle;
    private final AuthorizedDocumentWriter writer;
    private final DocumentService<BaobabDocument> documents;
    private final BaobabSecurityService security;
    private final BaobabFieldPolicies policies;
    private final AdSettings adSettings;
    public UserManagementController(BaobabAuthenticationGateway gateway,IdentityLifecycleService lifecycle,
            AuthorizedDocumentWriter writer,DocumentService<BaobabDocument> documents,BaobabSecurityService security, BaobabFieldPolicies policies, AdSettings adSettings) {
        this.gateway=gateway; this.lifecycle=lifecycle; this.writer=writer; this.documents=documents; this.security=security; this.policies=policies;this.adSettings=adSettings;
    }
    @GetMapping("/provider")
    public Map<String,Object> provider() {
        writer.require("User","READ");
        var provider=gateway.current();
        return Map.of("source",provider.source(),"capabilities",provider.capabilities(),
                "canManageAuthentication",AdSettingsController.allowed(adSettings,security),
                // Someone allowed to manage sign-in settings, on a server that has them turned off: Desk says how to turn them on.
                "authenticationSettingsOff",!adSettings.manageable() && security.hasDocumentPermission("User",BaobabUserFields.MANAGE_AUTHENTICATION),
                "canSync",security.hasDocumentPermission("User",BaobabUserFields.SYNC_USERS),
                "canCreate",security.hasDocumentPermission("User","CREATE"),
                "canWrite",security.hasDocumentPermission("User","WRITE"));
    }
    @GetMapping("/sync")
    public Map<String,Object> syncStatus() { return lifecycle.syncStatus(); }
    @PostMapping("/sync")
    public Map<String,String> sync() {
        AuditExecutionContext.action(AuditFields.USERS_SYNC,AuditCategory.SECURITY);
        return Map.of("job",lifecycle.sync());
    }
    @PostMapping("/{name}/refetch")
    public Map<String,String> refetch(@PathVariable String name) {
        AuditExecutionContext.action(AuditFields.USERS_REFETCH,AuditCategory.SECURITY);
        return Map.of("job",lifecycle.refetch(name));
    }
    @Transactional
    @PostMapping("/{name}/api-credentials")
    public ResponseEntity<Map<String,String>> rotate(@PathVariable String name) {
        AuditExecutionContext.action(AuditFields.USER_API_ROTATE,AuditCategory.SECURITY);
        requireCredentialFields();
        writer.require("User","WRITE");
        var current=writer.find("User",name).orElseThrow(()->new BaobabNotFoundException("User",name));
        String id=Objects.toString(current.getData().get("client_id"),"");
        if(id.isBlank()) id=BaobabApiKeys.newKey();
        String secret=BaobabApiKeys.newSecret();
        var saved=writer.write("User",name,Map.of("client_auth_enabled",true,"client_id",id,"client_secret",secret,"version",current.getVersion()),null);
        if(!Boolean.TRUE.equals(saved.fieldValue("client_auth_enabled")) || !id.equals(Objects.toString(saved.fieldValue("client_id"),"")))
            throw new BaobabPermissionDeniedException("API credential fields are protected by policy");
        return ResponseEntity.ok().header("Cache-Control","no-store").body(Map.of("clientId",id,"clientSecret",secret));
    }
    @DeleteMapping("/{name}/api-credentials")
    public void revoke(@PathVariable String name) {
        writer.require("User","WRITE");
        requireCredentialFields();
        AuditExecutionContext.action(AuditFields.USER_API_REVOKE,AuditCategory.SECURITY);
        var current=writer.find("User",name).orElseThrow(()->new BaobabNotFoundException("User",name));
        writer.write("User",name,Map.of("client_auth_enabled",false,"version",current.getVersion()),null);
    }
    private void requireCredentialFields() {
        if (!Collections.disjoint(policies.protectedFields("User"), Set.of("client_id","client_secret","client_auth_enabled")))
            throw new BaobabPermissionDeniedException("API credential fields are protected by policy");
    }
}
