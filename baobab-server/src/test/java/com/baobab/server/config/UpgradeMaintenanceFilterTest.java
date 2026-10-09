package com.baobab.server.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.assertj.core.api.Assertions.assertThat;

class UpgradeMaintenanceFilterTest {
    @TempDir Path root;

    @Test void normalRequestsPassWithoutMaintenance() throws Exception {
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        new UpgradeMaintenanceFilter(root).doFilter(new MockHttpServletRequest("POST", "/api/document/User"), response, chain);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test void maintenanceBlocksDeskPortalsAndApisButAllowsReadiness() throws Exception {
        Path marker = root.resolve(".baobab/state/upgrade-maintenance.json");
        Files.createDirectories(marker.getParent());
        Files.writeString(marker, "{\"phase\":\"failed\"}");
        for (String path : new String[]{"/api/document/User", "/desk-ui/login", "/task-portal/", "/api/auth/login"}) {
            var request = new MockHttpServletRequest("GET", "/baobab" + path);
            request.setContextPath("/baobab");
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            new UpgradeMaintenanceFilter(root).doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(chain.getRequest()).isNull();
            assertThat(response.getContentAsString()).doesNotContain(root.toString());
        }
        var request = new MockHttpServletRequest("GET", "/baobab/actuator/health/readiness");
        request.setContextPath("/baobab");
        var chain = new MockFilterChain();
        new UpgradeMaintenanceFilter(root).doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test void corruptedMarkerStillBlocksAndRemovalReopensRequests() throws Exception {
        var filter = new UpgradeMaintenanceFilter(root);
        var marker = root.resolve(".baobab/state/upgrade-maintenance.json");
        Files.createDirectories(marker.getParent()); Files.writeString(marker, "corrupt");
        var response = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/"), response, new MockFilterChain());
        assertThat(response.getStatus()).isEqualTo(503);
        Files.delete(marker);
        var chain = new MockFilterChain();
        filter.doFilter(new MockHttpServletRequest("GET", "/"), new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isNotNull();
    }
}
