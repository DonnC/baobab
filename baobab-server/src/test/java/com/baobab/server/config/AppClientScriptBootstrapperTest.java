package com.baobab.server.config;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.server.authoring.BaobabClientScriptDefinition;
import com.baobab.server.authoring.BaobabClientScriptService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An app's form script is a starting point: added where a document has none, never over an existing one. */
class AppClientScriptBootstrapperTest {

    private final WorkspaceAppResourceLoader loader = mock(WorkspaceAppResourceLoader.class);
    private final BaobabSecurityBootstrapper security = mock(BaobabSecurityBootstrapper.class);
    private final BResourceRegistry registry = mock(BResourceRegistry.class);
    private final BaobabClientScriptService scripts = mock(BaobabClientScriptService.class);

    private AppClientScriptBootstrapper bootstrapper(String fileName) {
        when(security.seededTenants()).thenReturn(List.of("default"));
        when(loader.loadInstalledAppClientScripts()).thenReturn(List.of(
                new WorkspaceAppResourceLoader.AppClientScript("task", fileName, "frm.on('refresh', () => {});")));
        return new AppClientScriptBootstrapper(loader, security, registry, scripts);
    }

    @Test
    void addsTheShippedScriptWhenTheDocumentHasNone() {
        when(registry.find("Project")).thenReturn(Optional.of(mock(BResourceDefinition.class)));
        when(scripts.find("Project")).thenReturn(Optional.empty());

        bootstrapper("Project.js").run(null);

        ArgumentCaptor<BaobabClientScriptDefinition> saved = ArgumentCaptor.forClass(BaobabClientScriptDefinition.class);
        verify(scripts).save(eq("Project"), saved.capture());
        assertThat(saved.getValue().script()).contains("frm.on('refresh'");
        assertThat(saved.getValue().enabled()).isTrue();
        assertThat(saved.getValue().metadata()).containsEntry(AppClientScriptBootstrapper.SHIPPED_BY, "task");
    }

    @Test
    void updatesACopyNobodyChangedWhenTheAppShipsANewVersion() {
        String old = "frm.on('refresh', () => { /* v1 */ });";
        when(registry.find("Project")).thenReturn(Optional.of(mock(BResourceDefinition.class)));
        when(scripts.find("Project")).thenReturn(Optional.of(new BaobabClientScriptDefinition(old, true, "1",
                Map.of(AppClientScriptBootstrapper.SHIPPED_FINGERPRINT, AppClientScriptBootstrapper.fingerprint(old)))));

        bootstrapper("Project.js").run(null);

        ArgumentCaptor<BaobabClientScriptDefinition> saved = ArgumentCaptor.forClass(BaobabClientScriptDefinition.class);
        verify(scripts).save(eq("Project"), saved.capture());
        assertThat(saved.getValue().script()).isEqualTo("frm.on('refresh', () => {});");
        assertThat(saved.getValue().metadata()).containsEntry(AppClientScriptBootstrapper.SHIPPED_FINGERPRINT,
                AppClientScriptBootstrapper.fingerprint("frm.on('refresh', () => {});"));
    }

    @Test
    void aCopyTrimmedWhenSavedStillCountsAsUnchanged() {
        String shippedFile = "frm.on('refresh', () => { /* v1 */ });\n";
        when(registry.find("Project")).thenReturn(Optional.of(mock(BResourceDefinition.class)));
        when(scripts.find("Project")).thenReturn(Optional.of(new BaobabClientScriptDefinition(shippedFile.trim(), true, "1",
                Map.of(AppClientScriptBootstrapper.SHIPPED_FINGERPRINT, AppClientScriptBootstrapper.fingerprint(shippedFile)))));

        bootstrapper("Project.js").run(null);

        verify(scripts).save(eq("Project"), any());
    }

    @Test
    void keepsAShippedCopyEditedInDesk() {
        String shipped = "frm.on('refresh', () => { /* v1 */ });";
        when(registry.find("Project")).thenReturn(Optional.of(mock(BResourceDefinition.class)));
        when(scripts.find("Project")).thenReturn(Optional.of(new BaobabClientScriptDefinition("// changed in Desk", true, "2",
                Map.of(AppClientScriptBootstrapper.SHIPPED_FINGERPRINT, AppClientScriptBootstrapper.fingerprint(shipped)))));

        bootstrapper("Project.js").run(null);

        verify(scripts, never()).save(anyString(), any());
    }

    @Test
    void keepsAScriptEditedInDesk() {
        when(registry.find("Project")).thenReturn(Optional.of(mock(BResourceDefinition.class)));
        when(scripts.find("Project")).thenReturn(Optional.of(
                new BaobabClientScriptDefinition("// edited in Desk", true, "3", Map.of())));

        bootstrapper("Project.js").run(null);

        verify(scripts, never()).save(anyString(), any());
    }

    @Test
    void skipsAScriptForAnUnknownDocument() {
        when(registry.find("Projct")).thenReturn(Optional.empty());

        bootstrapper("Projct.js").run(null);

        verify(scripts, never()).save(anyString(), any());
    }
}
