package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.DocumentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.env.Environment;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BaobabSecurityBootstrapperTest {
    final DocumentService<BaobabDocument> documents = mock(DocumentService.class);
    final BResourceRegistry resources = mock(BResourceRegistry.class);
    final BaobabAppRegistry apps = mock(BaobabAppRegistry.class);
    final Environment environment = mock(Environment.class);
    @BeforeEach void prepare() {
        when(documents.getDocument(anyString(), anyString())).thenReturn(Optional.empty());
        doAnswer(call -> { ((BaobabDocument) call.getArgument(1)).getData().putAll(call.getArgument(2)); return null; })
                .when(documents).hydrateDocument(anyString(), any(), anyMap());
        when(documents.insert(anyString(), any())).thenAnswer(call -> {
            BaobabDocument doc = call.getArgument(1);
            doc.setId(UUID.randomUUID());
            return doc;
        });
    }
    @Test void existingExampleUserIsNotOverwrittenOnRestart() {
        GenericDocument edited = new GenericDocument();
        edited.setId(UUID.randomUUID());
        edited.setName(BaobabSecurityService.DEVELOPER_EMAIL);
        edited.getData().put("display_name", "Changed by user");
        edited.getData().put("enabled", false);
        when(documents.getDocument("User", edited.getName())).thenReturn(Optional.of(edited));
        new BaobabSecurityBootstrapper(documents, resources, apps, false, environment).run(null);
        verify(documents, never()).save(any());
        verify(documents, never()).hydrateDocument(eq("User"), any(), argThat(map ->
                BaobabSecurityService.DEVELOPER_EMAIL.equals(map.get("email"))));
        assertThat(edited.getData().get("enabled")).isEqualTo(false);
    }
    @Test void normalStartupSeedsTwoIdentitiesWithoutKnownDemoCredentials() {
        new BaobabSecurityBootstrapper(documents, resources, apps, false, environment).run(null);
        var captured = ArgumentCaptor.forClass(BaobabDocument.class);
        verify(documents, times(2)).insert(eq("User"), captured.capture());
        assertThat(captured.getAllValues()).allSatisfy(user -> {
            assertThat(user.getData()).doesNotContainKeys("client_secret", "client_secret_hash", "client_id");
        });
        assertThat(captured.getAllValues()).extracting(user -> user.getData().get("email"))
                .containsExactly(BaobabSecurityService.ADMIN_EMAIL, BaobabSecurityService.DEVELOPER_EMAIL);
    }
    @Test void administratorRepairPreservesProfileFieldsAndExistingCredentials() {
        GenericDocument admin = new GenericDocument();
        admin.setId(UUID.randomUUID());
        admin.setName(BaobabSecurityService.ADMIN_EMAIL);
        when(documents.getDocument("User", admin.getName())).thenReturn(Optional.of(admin));
        when(documents.toDocumentMap("User", admin)).thenReturn(Map.of("display_name", "Custom Admin", "client_secret_hash", "hash"));
        when(documents.save(any())).thenAnswer(call -> call.getArgument(0));
        new BaobabSecurityBootstrapper(documents, resources, apps, false, environment).run(null);
        var captured = ArgumentCaptor.forClass(BaobabDocument.class);
        verify(documents).save(captured.capture());
        assertThat(captured.getValue().getData()).containsEntry("display_name", "Custom Admin")
                .containsEntry("client_secret_hash", "hash").containsEntry("enabled", true)
                .containsEntry("status", "Active");
    }
    @Test void healthyAdministratorIsNotSavedOnRestart() {
        UUID roleId = UUID.randomUUID();
        GenericDocument role = new GenericDocument();
        role.setId(roleId);
        when(documents.getDocument("Role", BaobabSecurityService.ROLE_SYSTEM_MANAGER)).thenReturn(Optional.of(role));
        GenericDocument admin = new GenericDocument();
        admin.setId(UUID.randomUUID());
        admin.setName(BaobabSecurityService.ADMIN_EMAIL);
        admin.getData().putAll(Map.of("email", admin.getName(), "enabled", true,
                "status", "Active", "primary_role", roleId.toString()));
        when(documents.getDocument("User", admin.getName())).thenReturn(Optional.of(admin));
        when(documents.toDocumentMap("User", admin)).thenReturn(admin.getData());
        new BaobabSecurityBootstrapper(documents, resources, apps, false, environment).run(null);
        verify(documents, never()).save(any());
    }
}
