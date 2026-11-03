package com.baobab.server.portal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PortalCacheFilterTest {

    @Test
    void hashedBuildOutputIsCachedForGoodAndEverythingElseIsRevalidated() {
        for (String hashed : new String[] {
                "/task-portal/main-6MLDFMPZ.js", "/task-portal/chunk-AYN7BPEV.js", "/task-portal/styles-4QBXR5S3.css",
                "/crm/assets/index-a1B2c3D4.js", "/crm/assets/inter-latin-400-normal.8f2d91ab.woff2"}) {
            assertThat(PortalCacheFilter.cacheControl(hashed)).as(hashed).isEqualTo(PortalCacheFilter.IMMUTABLE);
        }
        for (String plain : new String[] {
                "/task-portal/", "/task-portal/index.html", "/task-portal/polyfills.js", "/task-portal/favicon.ico",
                "/task-portal/projects/42", "/crm/assets/logo-dark.svg", "/crm/manifest.webmanifest"}) {
            assertThat(PortalCacheFilter.cacheControl(plain)).as(plain).isEqualTo(PortalCacheFilter.REVALIDATE);
        }
    }
}
