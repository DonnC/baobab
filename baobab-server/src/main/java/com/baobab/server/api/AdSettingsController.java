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
    public AdSettingsController(AdSettings settings,BaobabSecurityService security) { this.settings=settings;this.security=security; }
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
