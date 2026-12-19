package com.baobab.server.branding;

import com.baobab.core.security.TenantContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Branding for the sign-in page and Desk. Signed out, it is the site's branding (the {@code baobab.branding.workspace}
 * workspace); a request never chooses another workspace, so it reveals nothing about which workspaces exist. Signed
 * in, the user's own workspace's Branding applies.
 */
@RestController
public class BrandingController {
    private final BrandingService branding;
    private final BaobabBrandingProperties site;

    public BrandingController(BrandingService branding, BaobabBrandingProperties site) {
        this.branding = branding;
        this.site = site;
    }

    @GetMapping("/api/branding")
    public ResponseEntity<BrandingView> current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean signedIn = authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
        String workspace = signedIn ? TenantContext.current().map(execution -> execution.tenantId()).orElse(site.getWorkspace())
                : site.getWorkspace();
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePrivate()).body(branding.resolve(workspace));
    }
}
