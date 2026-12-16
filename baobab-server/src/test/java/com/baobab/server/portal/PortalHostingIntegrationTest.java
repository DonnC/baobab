package com.baobab.server.portal;

import com.baobab.server.BaobabServerApplication;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;

@SpringBootTest(classes = {BaobabServerApplication.class, PortalHostingIntegrationTest.Fixture.class},
        properties = "baobab.security.development-actor-auth-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PortalHostingIntegrationTest {
    @Autowired MockMvc mvc;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.baobab.core.security.BaobabAuthenticationProvider people;
    @Autowired com.baobab.core.service.DocumentService<com.baobab.core.document.BaobabDocument> documents;

    @Test void resolvesPublishedPublicPageWithoutPublishingUserSecurityMetadata() throws Exception {
        var page = new com.baobab.core.document.GenericDocument();
        page.setResourceType("WebPage");
        com.baobab.core.security.TenantContext.setCurrent(new com.baobab.core.security.TenantExecution(
                "default", "admin@baobab.local", java.util.Set.of(), true));
        try {
            documents.hydrateDocument("WebPage", page, java.util.Map.of("title", "Public information",
                    "module", "testapp", "route_path", "/public-information", "enabled", true,
                    "is_public", true, "template", "<p>Public information</p>"));
            documents.insert("WebPage", page);
        } finally { com.baobab.core.security.TenantContext.clear(); }
        mvc.perform(get("/api/web-pages/public/resolve").param("path", "/public-information"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.is_public").value(true))
                .andExpect(jsonPath("$.metadata.public").value(true))
                .andExpect(jsonPath("$.metadata.current_user").doesNotExist());
    }

    @Test void servesAnonymousShellAndDeepLinksWithoutOpeningDocumentApis() throws Exception {
        for (String path : List.of("/customer", "/customer/", "/customer/requests/123")) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-cache"))
                    .andExpect(content().string(containsString("portal-fixture")));
        }
        mvc.perform(get("/customer/main.js")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-cache"))
                .andExpect(content().string("console.log('portal-fixture')"));
        // A build's hashed bundle never changes under its name, so browsers keep it.
        mvc.perform(get("/customer/main-6MLDFMPZ.js")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "public, max-age=31536000, immutable"));
        mvc.perform(get("/customer/missing.js")).andExpect(status().isNotFound());
        mvc.perform(get("/api/document/User")).andExpect(status().isUnauthorized());
        mvc.perform(post("/customer/requests")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/web-pages/public/resolve").param("path", "/testapp/overview"))
                .andExpect(status().isForbidden());
    }

    @Test void aSessionThatMustChangeItsPasswordLoadsPagesButNoData() throws Exception {
        String admin = com.baobab.core.security.BaobabSecurityService.ADMIN_EMAIL;
        when(people.authenticate(any())).thenReturn(new com.baobab.core.security.BaobabAuthenticatedUser(admin, admin, admin,
                "Admin", "default", java.util.Set.of(), java.util.Map.of("passwordChangeRequired", true)));
        var cookie = mvc.perform(post("/api/auth/login").contentType("application/json")
                        .content("{\"username\":\"" + admin + "\",\"password\":\"first-password\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("baobab_session");

        mvc.perform(get("/customer/main.js").cookie(cookie)).andExpect(status().isOk());
        mvc.perform(get("/api/document/User").cookie(cookie)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR-AUTH-005"));
    }

    @TestConfiguration
    static class Fixture {
        @Bean @Primary PortalRegistry fixturePortals(ObjectMapper mapper) throws Exception {
            // Isolated generated assets; never register a portal in the developer's installed-app state.
            Path module = Path.of("target/portal-hosting-test").toAbsolutePath();
            Path resources = module.resolve("src/main/resources/baobab");
            Files.createDirectories(resources.resolve("portals/customer"));
            Files.writeString(resources.resolve("portals.json"),
                    "{\"version\":1,\"portals\":[{\"id\":\"customer\",\"prefix\":\"/customer\"}]}");
            Files.writeString(resources.resolve("portals/customer/index.html"),
                    "<base href=\"/customer/\"><p>portal-fixture</p>");
            Files.writeString(resources.resolve("portals/customer/main.js"), "console.log('portal-fixture')");
            Files.writeString(resources.resolve("portals/customer/main-6MLDFMPZ.js"), "console.log('hashed')");
            var loader = mock(WorkspaceAppResourceLoader.class);
            when(loader.installedAppModules()).thenReturn(List.of(
                    new WorkspaceAppResourceLoader.InstalledAppModule(null, module, List.of())));
            return new PortalRegistry(loader, mapper);
        }
    }
}
