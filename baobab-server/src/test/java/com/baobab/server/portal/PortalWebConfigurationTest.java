package com.baobab.server.portal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.assertj.core.api.Assertions.*;

class PortalWebConfigurationTest {
    @TempDir Path temporary;
    @Test void resolvesDeepLinksButNotMissingAssetsOrTraversal() throws Exception {
        Files.writeString(temporary.resolve("index.html"), "<app-root></app-root>");
        Files.writeString(temporary.resolve("main.js"), "console.log('ok')");
        var resolver = new PortalWebConfiguration.SpaResolver(temporary.toRealPath());
        var location = new FileSystemResource(temporary.toString() + "/");
        assertThat(resolver.resolveResource(null, "", java.util.List.of(location),
                org.mockito.Mockito.mock(org.springframework.web.servlet.resource.ResourceResolverChain.class))
                .getFilename()).isEqualTo("index.html");
        assertThat(resolver.getResource("requests/123", location).getFilename()).isEqualTo("index.html");
        assertThat(resolver.getResource("main.js", location).getFilename()).isEqualTo("main.js");
        assertThat(resolver.getResource("missing.js", location)).isNull();
        assertThat(resolver.getResource("../secret", location)).isNull();
        assertThat(resolver.getResource("%2e%2e/secret", location)).isNull();
        assertThat(resolver.getResource("..\\secret", location)).isNull();
    }
}
