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
    public AdSettingsController(AdSettings settings,BaobabSecurityService security,
            com.baobab.server.auth.BaobabAuthenticationGateway gateway,com.baobab.server.auth.PasswordConfirmation confirmation) {
        this.settings=settings;this.security=security;this.gateway=gateway;this.confirmation=confirmation;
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
