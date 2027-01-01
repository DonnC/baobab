package com.baobab.server.integration;

import com.baobab.core.document.IntegrationRequest;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.integration.BaobabIntegrationRequests;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.IntegrationRequestService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Integration Request records: kept as given, shortened when huge, found again, and behind permissions over REST. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IntegrationRequestIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    @Autowired private MockMvc mvc;
    /** Injected rather than through Baobab: the full suite runs several application contexts in one JVM. */
    @Autowired private BaobabIntegrationRequests requests;
    private String service;

    @BeforeEach
    void setUp() {
        service = "fiscal-" + UUID.randomUUID().toString().substring(0, 8);
        TenantContext.setCurrent(new TenantExecution(BaobabConstants.DEFAULT_TENANT, "tester", Set.of(), true));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void savesUpdatesAndFindsARequest() {
        IntegrationRequest sent = requests.save(IntegrationRequest.outbound(service, "submit-receipt")
                .about("Task", "task-1").endpoint("POST /v1/receipts?api_key=secret#top").externalId("RCPT-9")
                .request(Map.of("total", 12.5)));

        assertThat(sent.getName()).matches("IR-\\d{8}-\\d{6}");
        assertThat(sent.getStatus()).isEqualTo(IntegrationRequest.PENDING);
        assertThat(sent.getEndpoint()).isEqualTo("POST /v1/receipts");
        assertThat(sent.getRequest()).contains("12.5");

        IntegrationRequest done = requests.update(sent.getName(), IntegrationRequest.COMPLETED, 200, Map.of("fiscal_code", "Z1"), null);
        assertThat(done.getStatus()).isEqualTo(IntegrationRequest.COMPLETED);
        assertThat(done.getHttpStatus()).isEqualTo(200);
        assertThat(done.getResponse()).contains("Z1");
        assertThat(done.getRequest()).contains("12.5");

        assertThat(requests.byExternalId(service, "RCPT-9")).map(IntegrationRequest::getName).contains(sent.getName());
        assertThat(requests.find(Map.of(IntegrationRequest.REFERENCE_TYPE, "Task", IntegrationRequest.SERVICE, service), null, 10)
                .records()).extracting(IntegrationRequest::getName).containsExactly(sent.getName());
        assertThatThrownBy(() -> requests.find(Map.of("request", "x"), null, 10))
                .isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void shortensHugeBodiesAndRefusesUnknownValues() {
        String huge = "x".repeat(IntegrationRequestService.MAX_BODY_CHARS + 10);
        IntegrationRequest kept = requests.save(IntegrationRequest.inbound(service, "webhook").request(huge));
        assertThat(kept.getTruncated()).isTrue();
        assertThat(kept.getRequest()).startsWith("xxx").endsWith((huge.length()) + " characters in all")
                .hasSizeLessThan(IntegrationRequestService.MAX_BODY_CHARS + 100);

        assertThatThrownBy(() -> requests.save(IntegrationRequest.outbound(service, "x").status("Sent")))
                .isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> requests.save(IntegrationRequest.outbound(" ", "x")))
                .isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void restSavesReadsAndListsWithPermissions() throws Exception {
        String body = as(post("/api/integration-requests").contentType(MediaType.APPLICATION_JSON).content(
                "{\"direction\":\"Inbound\",\"service\":\"" + service + "\",\"action\":\"payment-confirmed\",\"externalId\":\"PAY-1\",\"request\":{\"amount\":5}}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String name = JsonPath.read(body, "$.name");

        as(patch("/api/integration-requests/" + name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"Completed\",\"httpStatus\":204}"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Completed"));
        as(get("/api/integration-requests/" + name), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.request").value(Matchers.containsString("amount")));
        as(get("/api/integration-requests").param("service", service).param("external_id", "PAY-1"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.requests[0].name").value(name))
                .andExpect(jsonPath("$.requests[0].request").doesNotExist());

        String stranger = "stranger-" + UUID.randomUUID() + "@example.org";
        as(get("/api/integration-requests/" + name), stranger).andExpect(status().isForbidden());
        as(post("/api/integration-requests").contentType(MediaType.APPLICATION_JSON)
                .content("{\"service\":\"x\",\"action\":\"y\"}"), stranger).andExpect(status().isForbidden());
        as(post("/api/document/IntegrationRequest").contentType(MediaType.APPLICATION_JSON)
                .content("{\"service_name\":\"x\",\"action\":\"y\"}"), ADMIN).andExpect(result ->
                assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(400));
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}
