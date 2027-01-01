package com.baobab.server.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.servers.BaobabServer;
import com.baobab.server.BaobabServerApplication;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** A running server is in its own list, with its site key's id, and only System Managers of the main workspace see it. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class ServersIntegrationTest {
    private static final TenantExecution MANAGER = new TenantExecution("default", BaobabSecurityService.ADMIN_EMAIL, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true);
    private static final TenantExecution CLERK = new TenantExecution("default", "clerk@example.com", Set.of("Employee"), false);

    @Autowired MockMvc mvc;

    @Test
    void theServerListsItselfForSystemManagersOnly() throws Exception {
        BaobabServer me = TenantContext.callAs(MANAGER, () -> Baobab.servers().thisServer());
        assertThat(me.siteKey()).isNotBlank().hasSize(16);
        assertThat(me.filesShared()).isTrue();
        assertThat(TenantContext.callAs(MANAGER, () -> Baobab.servers().list())).first().isEqualTo(me);
        assertThat(TenantContext.callAs(MANAGER, () -> Baobab.servers().problems())).isEmpty();
        assertThatThrownBy(() -> TenantContext.callAs(CLERK, () -> Baobab.servers().list())).isInstanceOf(BaobabPermissionDeniedException.class);

        mvc.perform(get("/api/system/servers").header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", BaobabSecurityService.ADMIN_EMAIL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.servers[0].id").value(me.id()))
                .andExpect(jsonPath("$.problems.length()").value(0));
        mvc.perform(get("/api/system/servers")).andExpect(status().is4xxClientError());
        mvc.perform(get("/api/system/redis/task/keys")).andExpect(status().is4xxClientError());
    }
}
