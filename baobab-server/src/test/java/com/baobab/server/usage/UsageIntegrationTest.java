package com.baobab.server.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSignInEvent;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** People signing in are counted once a day each; Desk's openings rank document types for the workspace and per person. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.audit.track-views=Role")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class UsageIntegrationTest {
    private static final String TENANT = "default";
    private static final TenantExecution MANAGER = new TenantExecution(TENANT, BaobabSecurityService.ADMIN_EMAIL, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true);
    private static final TenantExecution CLERK = new TenantExecution(TENANT, "clerk@example.com", Set.of("Employee"), false);

    @Autowired MockMvc mvc;
    @Autowired DeskUsage usage;

    private static BaobabSignInEvent signedIn(String who, String method) {
        return new BaobabSignInEvent(BaobabSignInEvent.Outcome.SUCCEEDED, TENANT, who, "127.0.0.1", "", method, "", Instant.now());
    }

    private MockHttpServletRequestBuilder asAdmin(MockHttpServletRequestBuilder request) {
        return request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", BaobabSecurityService.ADMIN_EMAIL);
    }

    @Test
    void signInsCountPeopleOnceADayAndNotPrograms() {
        TenantContext.runAs(MANAGER, () -> {
            long before = Baobab.usage().signIns().today();
            usage.on(signedIn("ana@example.com", BaobabSignInEvent.PASSWORD));
            usage.on(signedIn("ANA@example.com", BaobabSignInEvent.PASSWORD));
            usage.on(signedIn("ben@example.com", BaobabSignInEvent.PASSWORD));
            usage.on(signedIn("robot-client", BaobabSignInEvent.API_SECRET));
            usage.on(new BaobabSignInEvent(BaobabSignInEvent.Outcome.FAILED, TENANT, "eve@example.com", "127.0.0.1", "", BaobabSignInEvent.PASSWORD, "invalid credentials", Instant.now()));
            var counted = Baobab.usage().signIns();
            assertThat(counted.today() - before).isEqualTo(2);
            assertThat(counted.lastWeek()).isGreaterThanOrEqualTo(counted.today());
            assertThat(counted.lastMonth()).isGreaterThanOrEqualTo(counted.lastWeek());
        });
        assertThatThrownBy(() -> TenantContext.runAs(CLERK, () -> Baobab.usage().signIns())).isInstanceOf(BaobabPermissionDeniedException.class);
    }

    @Test
    void openingsRankTypesForTheWorkspaceAndThePerson() throws Exception {
        for (int i = 0; i < 3; i++) mvc.perform(asAdmin(post("/api/usage/opened/Role"))).andExpect(status().isNoContent());
        mvc.perform(asAdmin(post("/api/usage/opened/User"))).andExpect(status().isNoContent());
        mvc.perform(asAdmin(post("/api/usage/opened/No%20Such%20Type"))).andExpect(status().is4xxClientError());

        mvc.perform(asAdmin(get("/api/usage")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mostOpened[0].documentType").value("Role"))
                .andExpect(jsonPath("$.mostOpened[0].count").value(3))
                .andExpect(jsonPath("$.mostOpened[1].documentType").value("User"))
                .andExpect(jsonPath("$.signIns.today").isNumber());
        mvc.perform(asAdmin(get("/api/usage/mine")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].documentType").value("Role"))
                .andExpect(jsonPath("$[0].label").isNotEmpty());
        mvc.perform(get("/api/usage")).andExpect(status().is4xxClientError());
    }

    @Test
    void aRecordOfATypeThatTracksViewsSaysHowManyPeopleSawItThisWeek() throws Exception {
        String role = JsonPath.read(mvc.perform(asAdmin(post("/api/document/Role")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role_name\": \"Seen " + UUID.randomUUID().toString().substring(0, 8) + "\"}")))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
        mvc.perform(asAdmin(get("/api/usage/seen/Role/" + role))).andExpect(status().isOk()).andExpect(jsonPath("$.people").value(0));
        mvc.perform(asAdmin(get("/api/document/Role/" + role))).andExpect(status().isOk());
        mvc.perform(asAdmin(get("/api/document/Role/" + role))).andExpect(status().isOk());
        mvc.perform(asAdmin(get("/api/usage/seen/Role/" + role))).andExpect(jsonPath("$.people").value(1));
        // A type that does not track views has no count.
        mvc.perform(asAdmin(get("/api/usage/seen/User/" + BaobabSecurityService.ADMIN_EMAIL))).andExpect(jsonPath("$.people").value(-1));
        // A record nobody may read says nothing.
        mvc.perform(asAdmin(get("/api/usage/seen/Role/no-such-role"))).andExpect(status().is4xxClientError());
    }
}
