package com.baobab.server.portal;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PortalRegistryTest {
    @TempDir Path temporary;

    @Test void mountsOnlyInstalledResourcesAndRestrictsPublicMatcherToStaticReads() throws Exception {
        PortalRegistry registry = registry("/customer");
        assertThat(registry.portals()).hasSize(1);
        assertThat(registry.matches(new MockHttpServletRequest("GET", "/customer/requests/123"))).isTrue();
        assertThat(registry.matches(new MockHttpServletRequest("HEAD", "/customer/main.js"))).isTrue();
        assertThat(registry.matches(new MockHttpServletRequest("POST", "/customer/requests"))).isFalse();
        assertThat(registry.matches(new MockHttpServletRequest("GET", "/customer-other"))).isFalse();
        assertThat(registry.matches(new MockHttpServletRequest("GET", "/api/document/User"))).isFalse();
        var loader = mock(WorkspaceAppResourceLoader.class);
        when(loader.installedAppModules()).thenReturn(List.of());
        assertThat(new PortalRegistry(loader, new ObjectMapper()).portals()).isEmpty();
    }

    @Test void rejectsReservedPrefix() {
        assertThatThrownBy(() -> registry("/api/customer")).isInstanceOf(BaobabConfigurationException.class);
    }

    @Test void rejectsOverlappingPrefixes() throws Exception {
        registry("/customer");
        Files.writeString(temporary.resolve("src/main/resources/baobab/portals.json"),
                "{\"version\":1,\"portals\":[{\"id\":\"customer\",\"prefix\":\"/customer\"},{\"id\":\"nested\",\"prefix\":\"/customer/nested\"}]}");
        assertThatThrownBy(() -> new PortalRegistry(loader(), new ObjectMapper()))
                .isInstanceOf(BaobabConfigurationException.class);
    }

    private PortalRegistry registry(String prefix) throws Exception {
        Path root = temporary.resolve("src/main/resources/baobab");
        Files.createDirectories(root.resolve("portals/customer"));
        Files.writeString(root.resolve("portals/customer/index.html"), "<base href=\"/customer/\">");
        Files.writeString(root.resolve("portals.json"), "{\"version\":1,\"portals\":[{\"id\":\"customer\",\"prefix\":\"" + prefix + "\",\"metadata\":{}}]}");
        return new PortalRegistry(loader(), new ObjectMapper());
    }

    private WorkspaceAppResourceLoader loader() {
        var loader = mock(WorkspaceAppResourceLoader.class);
        when(loader.installedAppModules()).thenReturn(List.of(
                new WorkspaceAppResourceLoader.InstalledAppModule(null, temporary, List.of())));
        return loader;
    }
}
