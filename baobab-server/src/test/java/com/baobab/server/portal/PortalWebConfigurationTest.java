package com.baobab.server.portal;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.core.io.FileSystemResource;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.resource.ResourceResolverChain;
import org.springframework.web.servlet.resource.ResourceTransformerChain;
import static org.assertj.core.api.Assertions.*;

class PortalWebConfigurationTest {
    @TempDir Path temporary;
    @Test void transformsEntryPointForContextPathWithoutChangingAssets() throws Exception {
        Files.writeString(temporary.resolve("index.html"), "<html><head><base href=\"/test-portal/\"></head><body></body></html>");
        var request = new MockHttpServletRequest();
        request.setContextPath("/baobab");
        var index = new FileSystemResource(temporary.resolve("index.html"));
        var chain = Mockito.mock(ResourceTransformerChain.class);
        Mockito.when(chain.transform(request, index)).thenReturn(index);
        var transformed = new PortalWebConfiguration.PortalIndexTransformer("/test-portal", "").transform(request, index, chain);
        String html = new String(transformed.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(html).contains("<base href=\"/baobab/test-portal/\">");
        assertThat(html).contains("name=\"baobab-base-path\" content=\"/baobab\"");
        // Without a site address, Desk is the one on this server; with one, portals link there.
        assertThat(html).contains("name=\"baobab-desk-url\" content=\"/baobab/desk-ui\"");
        String sited = new String(new PortalWebConfiguration.PortalIndexTransformer("/test-portal", "https://erp.example.com/desk-ui")
                .transform(request, index, chain).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(sited).contains("name=\"baobab-desk-url\" content=\"https://erp.example.com/desk-ui\"");
        assertThat(Files.readString(index.getFile().toPath())).doesNotContain("/baobab/");
    }
    @Test void resolvesDeepLinksButNotMissingAssetsOrTraversal() throws Exception {
        Files.writeString(temporary.resolve("index.html"), "<app-root></app-root>");
        Files.writeString(temporary.resolve("main.js"), "console.log('ok')");
        var resolver = new PortalWebConfiguration.SpaResolver(temporary.toRealPath());
        var location = new FileSystemResource(temporary.toString() + "/");
        assertThat(resolver.resolveResource(null, "", List.of(location),
                Mockito.mock(ResourceResolverChain.class))
                .getFilename()).isEqualTo("index.html");
        assertThat(resolver.getResource("requests/123", location).getFilename()).isEqualTo("index.html");
        assertThat(resolver.getResource("main.js", location).getFilename()).isEqualTo("main.js");
        assertThat(resolver.getResource("missing.js", location)).isNull();
        assertThat(resolver.getResource("../secret", location)).isNull();
        assertThat(resolver.getResource("%2e%2e/secret", location)).isNull();
        assertThat(resolver.getResource("..\\secret", location)).isNull();
    }
}
