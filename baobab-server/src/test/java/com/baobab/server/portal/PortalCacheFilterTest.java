package com.baobab.server.portal;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class PortalCacheFilterTest {

    @Test
    void hashedBuildOutputIsCachedForGoodAndEverythingElseIsRevalidated() {
        for (String hashed : new String[] {
                "/test-portal/main-6MLDFMPZ.js", "/test-portal/chunk-AYN7BPEV.js", "/test-portal/styles-4QBXR5S3.css",
                "/crm/assets/index-a1B2c3D4.js", "/crm/assets/inter-latin-400-normal.8f2d91ab.woff2"}) {
            assertThat(PortalCacheFilter.cacheControl(hashed)).as(hashed).isEqualTo(PortalCacheFilter.IMMUTABLE);
        }
        for (String plain : new String[] {
                "/test-portal/", "/test-portal/index.html", "/test-portal/polyfills.js", "/test-portal/favicon.ico",
                "/test-portal/projects/42", "/crm/assets/logo-dark.svg", "/crm/manifest.webmanifest"}) {
            assertThat(PortalCacheFilter.cacheControl(plain)).as(plain).isEqualTo(PortalCacheFilter.REVALIDATE);
        }
    }

    @Test
    void deskPagesCarryAContentSecurityPolicyAndPortalsDoNot() throws Exception {
        PortalRegistry registry = Mockito.mock(PortalRegistry.class);
        Mockito.when(registry.matches(ArgumentMatchers.any())).thenReturn(true);
        PortalCacheFilter filter = new PortalCacheFilter(registry);
        for (String path : new String[] {"/desk-ui", "/desk-ui/", "/desk-ui/main-6MLDFMPZ.js", "/crm/", "/desk-uix/"}) {
            var request = new MockHttpServletRequest("GET", path);
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());
            String policy = response.getHeader("Content-Security-Policy");
            if (path.startsWith("/desk-ui") && !path.startsWith("/desk-uix"))
                assertThat(policy).as(path).contains("script-src 'self' 'unsafe-eval'").contains("connect-src 'self'")
                        .contains("frame-ancestors 'self'").doesNotContain("script-src 'self' 'unsafe-inline'");
            else assertThat(policy).as(path).isNull();
        }
    }
}
