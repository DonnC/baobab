package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** A page an app ships, through the real database: starting again is not an edit. */
@SpringBootTest(classes = BaobabServerApplication.class)
@ActiveProfiles("test")
class WebPageRestartIntegrationTest {

    @Autowired private WebPageBootstrapper pages;
    @Autowired private DocumentService<BaobabDocument> documents;

    @Test
    void startingAgainLeavesAShippedPageAlone() {
        List<Map<String, Object>> first = stored();
        assertThat(first).isNotEmpty();

        pages.run(new DefaultApplicationArguments());

        assertThat(stored()).isEqualTo(first);
    }

    private List<Map<String, Object>> stored() {
        return TenantContext.callAs(new TenantExecution("default", "admin@baobab.local", Set.of(), true),
                () -> documents.getList("WebPage", List.of(), 50, 0).stream()
                        .map(page -> documents.toDocumentMap("WebPage", documents.getDocument("WebPage", page.getName()).orElseThrow()))
                        .toList());
    }
}
