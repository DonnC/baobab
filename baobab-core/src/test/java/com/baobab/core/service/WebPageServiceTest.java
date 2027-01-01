package com.baobab.core.service;

import com.baobab.core.document.WebPage;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebPageServiceTest {
    @AfterEach void cleanup() { TenantContext.clear(); }
    @Test void rejectsDuplicateRouteButAllowsUpdatingItsOwner() {
        var database = mock(BaobabDB.class);
        var service = new WebPageService(database, mock(BResourceRegistry.class));
        WebPage existing = new WebPage();
        existing.setId(UUID.randomUUID());
        when(database.getList(eq(WebPage.class), anyList(), eq(2), eq(0))).thenReturn(List.of(existing));
        WebPage page = new WebPage();
        page.setTitle("Customer"); page.setModule("task"); page.setRoutePath("/customer/");
        TenantContext.setCurrent(new TenantExecution("test", "admin", Set.of(), true));
        assertThatThrownBy(() -> service.beforeValidate(page)).isInstanceOf(BaobabValidationException.class);
        page.setId(existing.getId());
        assertThatCode(() -> service.beforeValidate(page)).doesNotThrowAnyException();
        assertThat(page.getRoutePath()).isEqualTo("/customer");
    }
    @Test void rejectsReservedRoutesAndNonPublisherWrites() {
        var service = new WebPageService(mock(BaobabDB.class), mock(BResourceRegistry.class));
        WebPage page = new WebPage();
        page.setTitle("Customer"); page.setModule("task"); page.setRoutePath("/api/customer");
        TenantContext.setCurrent(new TenantExecution("test", "admin", Set.of(), true));
        assertThatThrownBy(() -> service.beforeValidate(page)).isInstanceOf(BaobabValidationException.class);
        page.setRoutePath("/customer");
        TenantContext.setCurrent(new TenantExecution("test", "user", Set.of("Employee"), false));
        assertThatThrownBy(() -> service.beforeValidate(page)).isInstanceOf(BaobabPermissionDeniedException.class);
    }
    @Test void anyRoleWithDesignRightsOnWebPageMayPublish() {
        var database = mock(BaobabDB.class);
        when(database.getList(eq(WebPage.class), anyList(), eq(2), eq(0))).thenReturn(List.of());
        var security = mock(BaobabSecurityService.class);
        var service = new WebPageService(database, mock(BResourceRegistry.class));
        service.setSecurityService(security);
        WebPage page = new WebPage();
        page.setTitle("Summary"); page.setModule("task"); page.setRoutePath("/task/summary");
        TenantContext.setCurrent(new TenantExecution("test", "builder", Set.of("Developer"), false));

        when(security.canDesign("WebPage")).thenReturn(false);
        assertThatThrownBy(() -> service.beforeValidate(page)).isInstanceOf(BaobabPermissionDeniedException.class);
        when(security.canDesign("WebPage")).thenReturn(true);
        assertThatCode(() -> service.beforeValidate(page)).doesNotThrowAnyException();
    }
}
