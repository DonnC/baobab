package com.baobab.server.config;

import com.baobab.core.module.InstalledAppsState;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.service.DocumentService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InstalledAppStatePersistenceBootstrapperTest {
    @Test void unchangedAppIsNotSavedOrAuditedAgain() {
        var loader = mock(WorkspaceAppResourceLoader.class);
        DocumentService<BaobabDocument> documents = mock(DocumentService.class);
        var manifest = new BaobabAppManifest("task", "task", "Task", "com.example.testapp", "baobab-testapp",
                "1.0", "1", List.of(), true, true, "Example", "Tasks");
        var app = new WorkspaceAppResourceLoader.ConfiguredAppModule(
                new InstalledAppsState.InstalledAppEntry("task", "baobab-testapp", true, true, 1),
                manifest, Path.of("task"), List.of());
        var bootstrap = new InstalledAppStatePersistenceBootstrapper(loader, documents);
        Map<String, Object> payload = ReflectionTestUtils.invokeMethod(bootstrap, "toInstalledAppPayload", app);
        var existing = new GenericDocument();
        existing.getData().putAll(payload);
        // JDBC JSON can represent integer fields as Longs instead of Integers.
        existing.getData().put("install_order", 1L);
        when(loader.configuredAppModules()).thenReturn(List.of(app));
        when(documents.getDocument("InstalledApp", "task")).thenReturn(Optional.of(existing));
        bootstrap.run(null);
        verify(documents, never()).save(any());
        verify(documents, never()).insert(anyString(), any());
    }

    @Test void aChangedAppIsSavedOverTheVersionItReplaces() {
        var loader = mock(WorkspaceAppResourceLoader.class);
        DocumentService<BaobabDocument> documents = mock(DocumentService.class);
        var manifest = new BaobabAppManifest("task", "task", "Task", "com.example.testapp", "baobab-testapp",
                "1.1", "1", List.of(), true, true, "Example", "Tasks");
        var app = new WorkspaceAppResourceLoader.ConfiguredAppModule(
                new InstalledAppsState.InstalledAppEntry("task", "baobab-testapp", true, true, 1),
                manifest, Path.of("task"), List.of());
        var existing = new GenericDocument();
        var id = UUID.randomUUID();
        existing.setId(id);
        existing.setVersion(7L);
        existing.getData().put("app_version", "1.0");
        when(loader.configuredAppModules()).thenReturn(List.of(app));
        when(documents.getDocument("InstalledApp", "task")).thenReturn(Optional.of(existing));
        new InstalledAppStatePersistenceBootstrapper(loader, documents).run(null);
        verify(documents).save(argThat(saved -> Long.valueOf(7L).equals(saved.getVersion()) && id.equals(saved.getId())));
    }
}
