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
        var controller=new AdSettingsController(settings,security,mock(BaobabAuthenticationGateway.class),mock(PasswordConfirmation.class),mock(DirectoryTrust.class));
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

    @Test void applyingNeedsThePasswordAgainAndChangesNothingWhenItIsWrong() {
        var settings=mock(AdSettings.class);var security=mock(BaobabSecurityService.class);
        var gateway=mock(BaobabAuthenticationGateway.class);var confirmation=mock(PasswordConfirmation.class);
        var controller=new AdSettingsController(settings,security,gateway,confirmation,mock(DirectoryTrust.class));
        when(settings.managementTenant()).thenReturn("default");when(settings.manageable()).thenReturn(true);
        when(security.hasDocumentPermission("User",BaobabUserFields.MANAGE_AUTHENTICATION)).thenReturn(true);
        when(settings.view()).thenReturn(java.util.Map.of());
        TenantContext.runAs(new TenantExecution("default","admin",java.util.Set.of(),false),()->{
            doThrow(new BaobabPermissionDeniedException("That password is not right.")).when(confirmation).confirm(null,"wrong");
            assertThatThrownBy(()->controller.apply(java.util.Map.of("password","wrong"),null)).isInstanceOf(BaobabPermissionDeniedException.class);
            verify(settings,never()).reload();verify(gateway,never()).rebuild();
            controller.apply(java.util.Map.of("password","right"),null);
            var order=inOrder(confirmation,settings,gateway);
            order.verify(confirmation).confirm(null,"right");order.verify(settings).reload();order.verify(gateway).rebuild();
        });
    }
}
