package com.baobab.server.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** A create sent twice with one Idempotency-Key makes one record; the retry gets the first answer. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class IdempotencyIntegrationTest {

    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String DEVELOPER = BaobabSecurityService.DEVELOPER_EMAIL;

    @Autowired private MockMvc mvc;

    @Test
    void aRetriedCreateMakesOneRecordAndGetsTheFirstAnswer() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String key = "create-role-" + suffix;
        String first = as(create("Once " + suffix).header("Idempotency-Key", key), ADMIN)
                .andExpect(status().isCreated()).andExpect(header().doesNotExist("Idempotency-Replayed"))
                .andReturn().getResponse().getContentAsString();
        String again = as(create("Once " + suffix).header("Idempotency-Key", key), ADMIN)
                .andExpect(status().isCreated()).andExpect(header().string("Idempotency-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(again, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        List<String> found = JsonPath.read(as(get("/api/document/Role")
                .param("filters", "[[\"role_name\",\"=\",\"Once " + suffix + "\"]]"), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$[*].id");
        assertThat(found).hasSize(1);

        as(create("Other " + suffix).header("Idempotency-Key", key), ADMIN)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BB-35"));
        as(create("Other " + suffix).header("Idempotency-Key", key), DEVELOPER)
                .andExpect(status().isCreated()).andExpect(header().doesNotExist("Idempotency-Replayed"));
        as(create("Bad " + suffix).header("Idempotency-Key", "has spaces in it"), ADMIN)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BB-30"));
    }

    @Test
    void aRefusalIsKeptTooButNoHeaderMeansNothingIsKept() throws Exception {
        String key = "empty-" + UUID.randomUUID();
        int refused = as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON).content("{}").header("Idempotency-Key", key), ADMIN)
                .andReturn().getResponse().getStatus();
        assertThat(refused).isBetween(400, 499);
        as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON).content("{}").header("Idempotency-Key", key), ADMIN)
                .andExpect(status().is(refused)).andExpect(header().string("Idempotency-Replayed", "true"));

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        as(create("Plain " + suffix), ADMIN).andExpect(status().isCreated());
        as(create("Plain " + suffix), ADMIN).andExpect(status().is4xxClientError()).andExpect(header().doesNotExist("Idempotency-Replayed"));
    }

    private static MockHttpServletRequestBuilder create(String role) {
        return post("/api/document/Role").contentType(MediaType.APPLICATION_JSON).content("{\"role_name\": \"" + role + "\"}");
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header(BaobabConstants.HEADER_TENANT, "default").header(BaobabConstants.HEADER_ACTOR, actor));
    }
}
