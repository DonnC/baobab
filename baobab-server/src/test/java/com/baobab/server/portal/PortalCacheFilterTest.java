package com.baobab.server.portal;

import org.junit.jupiter.api.Test;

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
}
