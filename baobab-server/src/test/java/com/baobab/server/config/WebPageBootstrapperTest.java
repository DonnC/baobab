package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.service.DocumentService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Shipped pages update while nobody changed them, like shipped client scripts; edited pages are kept. */
class WebPageBootstrapperTest {
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    @Test
    void anEditedLegacyPageIsKept() throws Exception {
        GenericDocument page = page(3L, Map.of("template", "<p>mine</p>"));
        DocumentService<BaobabDocument> documents = documents(page);
        run(documents, seed("<p>new</p>"));
        verify(documents, never()).save(any());
    }

    @Test
    void anUntouchedLegacyPageIsUpdatedAndRemembersTheShippedVersion() throws Exception {
        GenericDocument page = page(0L, Map.of("template", "<p>old</p>"));
        DocumentService<BaobabDocument> documents = documents(page);
        run(documents, seed("<p>new</p>"));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(documents, atLeastOnce()).hydrateDocument(eq("WebPage"), eq(page), payload.capture());
        assertThat(payload.getValue()).containsEntry("template", "<p>new</p>").containsKey(WebPageBootstrapper.SHIPPED_FINGERPRINT)
                .doesNotContainKey("route_path");
        verify(documents, atLeastOnce()).save(page);
    }

    @Test
    void aPageEditedAfterAShippedVersionIsKept() throws Exception {
        String shipped = fingerprintOf(seed("<p>v1</p>"));
        Map<String, Object> edited = new LinkedHashMap<>();
        edited.put("title", "Summary");
        edited.put("template", "<p>changed in Desk</p>");
        edited.put(WebPageBootstrapper.SHIPPED_FINGERPRINT, shipped);
        DocumentService<BaobabDocument> documents = documents(page(4L, edited));
        run(documents, seed("<p>v2</p>"));
        verify(documents, never()).save(any());
    }

    private static String fingerprintOf(JsonNode seed) throws Exception {
        GenericDocument page = page(0L, Map.of());
        DocumentService<BaobabDocument> documents = documents(page);
        run(documents, seed);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(documents, atLeastOnce()).hydrateDocument(eq("WebPage"), eq(page), payload.capture());
        return payload.getValue().get(WebPageBootstrapper.SHIPPED_FINGERPRINT).toString();
    }

    private static void run(DocumentService<BaobabDocument> documents, JsonNode seed) {
        var loader = mock(WorkspaceAppResourceLoader.class);
        when(loader.loadInstalledAppWebPageSeeds()).thenReturn(List.of(seed));
        new WebPageBootstrapper(documents, JSON, loader).run(null);
    }

    private static JsonNode seed(String template) {
        return JSON.valueToTree(Map.of("route_path", "/test/page", "title", "Summary", "template", template));
    }

    private static GenericDocument page(long version, Map<String, Object> values) {
        GenericDocument page = new GenericDocument();
        page.setName("page-1");
        page.setVersion(version);
        page.getAdditionalData().putAll(values);
        return page;
    }

    @SuppressWarnings("unchecked")
    private static DocumentService<BaobabDocument> documents(GenericDocument page) {
        DocumentService<BaobabDocument> documents = mock(DocumentService.class);
        when(documents.getList(anyString(), anyList(), anyInt(), anyInt())).thenReturn(List.of(page));
        when(documents.getDocument(anyString(), anyString())).thenReturn(Optional.of(page));
        Map<String, Object> stored = new LinkedHashMap<>(page.getAdditionalData());
        stored.putIfAbsent("title", "Summary");
        when(documents.toDocumentMap(anyString(), any())).thenReturn(stored);
        return documents;
    }
}
