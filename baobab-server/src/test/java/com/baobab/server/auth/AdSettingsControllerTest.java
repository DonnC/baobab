package com.baobab.server.auth;
import com.baobab.server.api.AdSettingsController;
import com.baobab.core.security.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdSettingsControllerTest {
    @Test void managementRequiresDeploymentOptInTenantAndDedicatedPermission() {
        var settings=mock(AdSettings.class);var security=mock(BaobabSecurityService.class);
        var controller=new AdSettingsController(settings,security);
        when(settings.managementTenant()).thenReturn("default");
        TenantContext.runAs(new TenantExecution("default","admin",java.util.Set.of(),false),()->{
            assertThatThrownBy(controller::get).isInstanceOf(BaobabPermissionDeniedException.class);
            when(settings.manageable()).thenReturn(true);
            assertThatThrownBy(controller::get).isInstanceOf(BaobabPermissionDeniedException.class);
            when(security.hasDocumentPermission("User",BaobabUserFields.MANAGE_AUTHENTICATION)).thenReturn(true);
            when(settings.view()).thenReturn(java.util.Map.of("hasBindPassword",true));
            assertThat(controller.get().getHeaders().getCacheControl()).isEqualTo("no-store");
        });
        TenantContext.runAs(new TenantExecution("other","admin",java.util.Set.of(),false),()->
            assertThatThrownBy(controller::get).isInstanceOf(BaobabPermissionDeniedException.class));
    }
}
