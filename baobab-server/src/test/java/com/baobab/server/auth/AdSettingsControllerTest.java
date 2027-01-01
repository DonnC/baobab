package com.baobab.server.auth;
import com.baobab.core.exception.BaobabConfirmationRequiredException;
import com.baobab.server.api.AdSettingsController;
import com.baobab.core.security.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdSettingsControllerTest {
    @Test void managementRequiresDeploymentOptInTenantAndDedicatedPermission() {
        var settings=mock(AdSettings.class);var security=mock(BaobabSecurityService.class);
        var controller=new AdSettingsController(settings,security,mock(BaobabAuthenticationGateway.class),mock(BaobabConfirmations.class),mock(DirectoryTrust.class));
        when(settings.managementTenant()).thenReturn("default");
        TenantContext.runAs(new TenantExecution("default","admin",Set.of(),false),()->{
            assertThatThrownBy(controller::get).isInstanceOf(BaobabPermissionDeniedException.class);
            when(settings.manageable()).thenReturn(true);
            assertThatThrownBy(controller::get).isInstanceOf(BaobabPermissionDeniedException.class);
            when(security.hasDocumentPermission("User",BaobabUserFields.MANAGE_AUTHENTICATION)).thenReturn(true);
            when(settings.view()).thenReturn(Map.of("hasBindPassword",true));
            assertThat(controller.get().getHeaders().getCacheControl()).isEqualTo("no-store");
        });
        TenantContext.runAs(new TenantExecution("other","admin",Set.of(),false),()->
            assertThatThrownBy(controller::get).isInstanceOf(BaobabPermissionDeniedException.class));
    }

    @Test void applyingNeedsARecentConfirmationAndChangesNothingWithoutOne() {
        var settings=mock(AdSettings.class);var security=mock(BaobabSecurityService.class);
        var gateway=mock(BaobabAuthenticationGateway.class);var confirmation=mock(BaobabConfirmations.class);
        var controller=new AdSettingsController(settings,security,gateway,confirmation,mock(DirectoryTrust.class));
        when(settings.managementTenant()).thenReturn("default");when(settings.manageable()).thenReturn(true);
        when(security.hasDocumentPermission("User",BaobabUserFields.MANAGE_AUTHENTICATION)).thenReturn(true);
        when(settings.view()).thenReturn(Map.of());
        TenantContext.runAs(new TenantExecution("default","admin",Set.of(),false),()->{
            doThrow(new BaobabConfirmationRequiredException("Confirm it is you first.")).when(confirmation).require();
            assertThatThrownBy(()->controller.apply(Map.of(),null)).isInstanceOf(BaobabPermissionDeniedException.class);
            verify(settings,never()).reload();verify(gateway,never()).rebuild();
            doNothing().when(confirmation).require();
            controller.apply(Map.of(),null);
            var order=inOrder(confirmation,settings,gateway);
            order.verify(confirmation).require();order.verify(settings).reload();order.verify(gateway).rebuild();
        });
    }
}
