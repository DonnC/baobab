package com.baobab.server.sharing;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabPermissionEvaluator;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code hasPermission(#id, 'Task', 'WRITE')} asks about one record, so it answers for that record, not for the type. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(RecordCheckIntegrationTest.Scopes.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RecordCheckIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired MockMvc mvc;
    @Autowired BaobabPermissionEvaluator evaluator;

    private String suffix;

    /** Checkers work only on tasks whose subject starts with Mine. */
    @TestConfiguration
    static class Scopes {
        @Bean
        BaobabRecordScope checkerScope() {
            return type -> "Task".equals(type) && TenantContext.current().map(TenantExecution::userId).orElse("").startsWith("checker")
                    ? List.of(new FilterCriterion("subject", SqlFilterOperator.LIKE, "Mine%")) : List.of();
        }
    }

    @BeforeEach
    void names() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void aRecordCheckAnswersForThatRecord() throws Exception {
        String role = role("Checker", "\"has_read\": true, \"has_write\": true");
        String checker = user("checker", role);
        String mine = task("Mine " + suffix), theirs = task("Theirs " + suffix);

        TenantContext.callAs(new TenantExecution("default", checker, Set.of(), false), () -> {
            var auth = new TestingAuthenticationToken(checker, "n/a");
            // The type-level form is unchanged.
            assertThat(evaluator.hasPermission(auth, "Task", "WRITE")).isTrue();
            // The record form answers for the record: in reach, out of reach, missing.
            assertThat(evaluator.hasPermission(auth, mine, "Task", "WRITE")).isTrue();
            assertThat(evaluator.hasPermission(auth, theirs, "Task", "WRITE")).isFalse();
            assertThat(evaluator.hasPermission(auth, theirs, "Task", "READ")).isFalse();
            assertThat(evaluator.hasPermission(auth, UUID.randomUUID().toString(), "Task", "READ")).isFalse();
            assertThat(evaluator.hasPermission(auth, mine, "Task", "DELETE")).isFalse();
            return null;
        });
    }

    private String task(String subject) throws Exception {
        String body = as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \"" + subject + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.name");
    }

    private String role(String label, String rights) throws Exception {
        String role = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"" + label + " " + suffix + "\"}"), ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + role + "\", \"document_type\": \"Task\", " + rights + "}"), ADMIN).andExpect(status().isCreated());
        return role;
    }

    private String user(String label, String role) throws Exception {
        String email = label + "-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + email + "\", \"first_name\": \"" + label
                + "\", \"primary_role\": \"" + role + "\"}"), ADMIN).andExpect(status().isCreated());
        return email;
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}
