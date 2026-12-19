package com.baobab.server.portal;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import com.baobab.server.config.BaobabWorkspaceLocator;
import tools.jackson.databind.ObjectMapper;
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

    @Test void productionDeskIsAStaticBundleNotAnApiPermissionGrant() throws Exception {
        Files.createDirectories(temporary.resolve(".baobab"));
        Files.writeString(temporary.resolve(".baobab/production-runtime.json"), "{}");
        Path desk = temporary.resolve("runtime/desk");
        Files.createDirectories(desk);
        Files.writeString(desk.resolve("index.html"), "<base href=\"/desk-ui/\">");
        var locator = mock(BaobabWorkspaceLocator.class);
        when(locator.workspaceRoot()).thenReturn(temporary);
        var loader = mock(WorkspaceAppResourceLoader.class);
        when(loader.installedAppModules()).thenReturn(List.of());
        var registry = new PortalRegistry(loader, tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), locator);
        assertThat(registry.matches(new MockHttpServletRequest("GET", "/desk-ui/login"))).isTrue();
        assertThat(registry.matches(new MockHttpServletRequest("POST", "/desk-ui/login"))).isFalse();
        assertThat(registry.matches(new MockHttpServletRequest("GET", "/api/document/User"))).isFalse();
        assertThat(PortalRegistry.validPrefix("/desk-ui/custom" )).isFalse();
    }

    @Test void deskOutsideTheWorkspaceNeedsAnAbsolutePath() throws Exception {
        Path workspace = temporary.resolve("project");
        Path desk = temporary.resolve("runtime/desk/browser");
        Files.createDirectories(workspace);
        Files.createDirectories(desk);
        Files.writeString(desk.resolve("index.html"), "<base href=\"/desk-ui/\">");
        var locator = mock(BaobabWorkspaceLocator.class);
        when(locator.workspaceRoot()).thenReturn(workspace);
        var loader = mock(WorkspaceAppResourceLoader.class);
        when(loader.installedAppModules()).thenReturn(List.of());
        var mapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
        assertThatThrownBy(() -> new PortalRegistry(loader, mapper, locator, "../runtime/desk/browser"))
                .isInstanceOf(BaobabConfigurationException.class).hasMessageContaining("escapes");
        var registry = new PortalRegistry(loader, mapper, locator, desk.toString());
        assertThat(registry.matches(new MockHttpServletRequest("GET", "/desk-ui/login"))).isTrue();
    }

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
        assertThat(new PortalRegistry(loader, tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build()).portals()).isEmpty();
    }

    @Test void rejectsReservedPrefix() {
        assertThatThrownBy(() -> registry("/api/customer")).isInstanceOf(BaobabConfigurationException.class);
    }

    @Test void rejectsOverlappingPrefixes() throws Exception {
        registry("/customer");
        Files.writeString(temporary.resolve("src/main/resources/baobab/portals.json"),
                "{\"version\":1,\"portals\":[{\"id\":\"customer\",\"prefix\":\"/customer\"},{\"id\":\"nested\",\"prefix\":\"/customer/nested\"}]}");
        assertThatThrownBy(() -> new PortalRegistry(loader(), tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build()))
                .isInstanceOf(BaobabConfigurationException.class);
    }

    private PortalRegistry registry(String prefix) throws Exception {
        Path root = temporary.resolve("src/main/resources/baobab");
        Files.createDirectories(root.resolve("portals/customer"));
        Files.writeString(root.resolve("portals/customer/index.html"), "<base href=\"/customer/\">");
        Files.writeString(root.resolve("portals.json"), "{\"version\":1,\"portals\":[{\"id\":\"customer\",\"prefix\":\"" + prefix + "\",\"metadata\":{}}]}");
        return new PortalRegistry(loader(), tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build());
    }

    private WorkspaceAppResourceLoader loader() {
        var loader = mock(WorkspaceAppResourceLoader.class);
        when(loader.installedAppModules()).thenReturn(List.of(
                new WorkspaceAppResourceLoader.InstalledAppModule(null, temporary, List.of())));
        return loader;
    }
}
