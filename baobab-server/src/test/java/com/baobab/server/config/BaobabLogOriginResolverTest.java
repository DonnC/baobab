package com.baobab.server.config;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.utils.BaobabConstants;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabLogOriginResolverTest {

    @Test
    void shouldResolveCoreOriginForCoreDocuments() {
        BResourceRegistry resourceRegistry = Mockito.mock(BResourceRegistry.class);
        BaobabAppRegistry appRegistry = Mockito.mock(BaobabAppRegistry.class);
        Mockito.when(resourceRegistry.find("RolePermission")).thenReturn(Optional.of(new BResourceDefinition(
                "RolePermission",
                "Role Permission",
                "core",
                "tabRolePermission",
                true,
                "autoincrement",
                false,
                List.<BFieldDefinition>of())));

        BaobabLogOriginResolver resolver = new BaobabLogOriginResolver(resourceRegistry, appRegistry);

        assertThat(resolver.resolve("/api/document/RolePermission")).isEqualTo(BaobabConstants.Logging.ORIGIN_CORE);
    }

    @Test
    void shouldResolveInstalledAppNameForAppDocumentRequests() {
        BResourceRegistry resourceRegistry = Mockito.mock(BResourceRegistry.class);
        BaobabAppRegistry appRegistry = Mockito.mock(BaobabAppRegistry.class);
        Mockito.when(resourceRegistry.find("Project")).thenReturn(Optional.of(new BResourceDefinition(
                "Project",
                "Project",
                "task",
                "tabProject",
                true,
                "field:project_name",
                false,
                List.<BFieldDefinition>of())));
        Mockito.when(appRegistry.listAll()).thenReturn(List.of(new BaobabAppManifest(
                "task",
                "task",
                "Task",
                "com.baobab.testapp",
                "baobab-testapp",
                "1.0.0",
                "1",
                List.of(),
                true,
                true,
                "Baobab",
                "Task app")));

        BaobabLogOriginResolver resolver = new BaobabLogOriginResolver(resourceRegistry, appRegistry);

        assertThat(resolver.resolve("/api/document/Project")).isEqualTo("task");
    }
}
