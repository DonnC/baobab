package com.baobab.server.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import java.time.Duration;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.scheduling.enabled=false")
@AutoConfigureMockMvc
@Import(TraceIntegrationTest.Failing.class)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TraceIntegrationTest {

    @RestController
    static class Failing {
        @GetMapping("/api/test/trace-failure")
        String fail() {
            throw new IllegalStateException("The press jammed");
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test
    void aReferenceFindsItsFailureEvenAfterItHappenedAgain() throws Exception {
        JsonNode first = failure();
        String reference = first.get("reference").asString();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> trace(reference)
                .andExpect(jsonPath("$.exceptions.length()").value(1)));
        JsonNode second = failure();
        assertThat(reference).startsWith("REQ-").isNotEqualTo(second.get("reference").asString());
        assertThat(first.get("detail").asString()).contains(reference).doesNotContain("press jammed");

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> trace("Reference: " + reference.toLowerCase() + ".")
                .andExpect(jsonPath("$.reference").value(reference))
                .andExpect(jsonPath("$.activity[0].request_id").value(reference))
                .andExpect(jsonPath("$.activity[0].reason_code").value("ERR-SYS-999"))
                .andExpect(jsonPath("$.exceptions.length()").value(1))
                .andExpect(jsonPath("$.exceptions[0].occurrences").value(2))
                .andExpect(jsonPath("$.exceptions[0].root_cause").value(Matchers.containsString("The press jammed"))));

        String issue = mapper.readTree(trace(reference).andReturn().getResponse().getContentAsString())
                .at("/exceptions/0/issue").asString();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> trace(issue)
                .andExpect(jsonPath("$.exceptions.length()").value(1))
                .andExpect(jsonPath("$.activity.length()").value(2)));
    }

    @Test
    void aRefusalAndAFailedSignInHaveOneToo() throws Exception {
        String missing = reference(mvc.perform(as(get("/api/document/User/nobody@example.com"))).andExpect(status().isNotFound()));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> trace(missing)
                .andExpect(jsonPath("$.activity[0].reason_code").value("ERR-RES-003")).andExpect(jsonPath("$.exceptions").isEmpty()));

        String signIn = reference(mvc.perform(post("/api/auth/login").contentType("application/json")
                .content("{\"username\":\"nobody@example.com\",\"password\":\"wrong\"}")).andExpect(status().isUnauthorized()));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> trace(signIn)
                .andExpect(jsonPath("$.activity[0].installation").value(true)));
    }

    @Test
    void aClientsOwnIdIsFound() throws Exception {
        mvc.perform(as(get("/api/document/User/nobody@example.com")).header(BaobabConstants.HEADER_REQUEST_ID, "order-sync-77"));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> trace("order-sync-77")
                .andExpect(jsonPath("$.activity.length()").value(1)));
    }

    @Test
    void onlyThoseWhoMayReadTheLogsCanSearch() throws Exception {
        mvc.perform(get("/api/trace").param("reference", "REQ-261216-7K4M2QXP")).andExpect(status().is4xxClientError());
        mvc.perform(get("/api/trace").param("reference", "REQ-261216-7K4M2QXP").header(BaobabConstants.HEADER_TENANT, "default")
                .header(BaobabConstants.HEADER_ACTOR, "someone@example.com")).andExpect(status().is4xxClientError());
        mvc.perform(as(get("/api/trace")).param("reference", " ")).andExpect(status().isBadRequest());
    }

    private JsonNode failure() throws Exception {
        return mapper.readTree(mvc.perform(as(get("/api/test/trace-failure"))).andExpect(status().isInternalServerError())
                .andReturn().getResponse().getContentAsString());
    }

    private String reference(org.springframework.test.web.servlet.ResultActions answer) throws Exception {
        return mapper.readTree(answer.andReturn().getResponse().getContentAsString()).get("reference").asString();
    }

    private org.springframework.test.web.servlet.ResultActions trace(String reference) throws Exception {
        return mvc.perform(as(get("/api/trace")).param("reference", reference)).andExpect(status().isOk());
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request) {
        return request.header(BaobabConstants.HEADER_TENANT, "default").header(BaobabConstants.HEADER_ACTOR, BaobabSecurityService.ADMIN_EMAIL);
    }
}
