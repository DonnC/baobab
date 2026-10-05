package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.service.DocumentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class WebPageBootstrapperTest {
    @Test void startupDoesNotOverwriteExistingTenantPage() throws Exception {
        DocumentService<BaobabDocument> documents = mock(DocumentService.class);
        when(documents.getList(anyString(), anyList(), anyInt(), anyInt()))
                .thenReturn(List.of(new GenericDocument()));
        var loader = mock(WorkspaceAppResourceLoader.class);
        when(loader.loadInstalledAppWebPageSeeds()).thenReturn(List.of());
        new WebPageBootstrapper(documents, new ObjectMapper(), loader).run(null);
        verify(documents, never()).save(any());
        verify(documents, never()).hydrateDocument(anyString(), any(), anyMap());
    }
}
