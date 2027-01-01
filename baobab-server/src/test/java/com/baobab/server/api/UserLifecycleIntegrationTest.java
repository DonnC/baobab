package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import com.baobab.core.document.User;
import com.baobab.core.security.*;
import com.baobab.core.service.UserService;
import com.baobab.core.exception.BaobabValidationException;
import java.nio.charset.StandardCharsets;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(classes=BaobabServerApplication.class,properties={"baobab.security.authentication.local.enabled=true","baobab.security.registration.enabled=true","baobab.security.development-actor-auth-enabled=false","baobab.scheduling.enabled=false"})
@AutoConfigureMockMvc @ActiveProfiles("test") @DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class UserLifecycleIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserService users;
    @Autowired JdbcTemplate jdbc;
    private static final String ADMIN="Basic "+Base64.getEncoder().encodeToString("developer-client:developer-secret".getBytes(StandardCharsets.UTF_8));
    private String email() { return "user-"+UUID.randomUUID()+"@example.org"; }
    private Map<String,Object> registration(String email) {
        return Map.of("tenantId","default","email",email,"firstName","Test","password","A-strong-test-passphrase!","additionalData",Map.of("department","Research","roles",List.of("System Manager")));
    }
    private String register(String email) throws Exception {
        return mvc.perform(post("/api/auth/register").header("X-Baobab-Tenant","default").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(registration(email))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    }
    @Test void enrollmentPersistsOptionalProfileAndExtensionDataWithoutPrivilegeInjection() throws Exception {
        String email=email(); String result=register(email);
        assertThat(mapper.readTree(result).get("id").asString("")).isNotBlank();
        TenantContext.runAs(TenantContext.system("default"),()->{
            var user=users.getDocument("User",email).orElseThrow();
            assertThat(user.getPhone()).isNull();
            assertThat(user.getPrimaryRole()).isNull();
            assertThat(user.getRoleAssignments()).isEmpty();
            assertThat(((Map<?,?>)user.getData().get(BaobabUserFields.PROVIDER_DATA)).get("department")).isEqualTo("Research");
        });
        mvc.perform(get("/api/users/provider")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/document/User/"+email).header("Authorization",ADMIN)).andExpect(status().isOk())
                .andExpect(jsonPath("$.provider_data").doesNotExist()).andExpect(jsonPath("$.identity_source").value("local"));
    }
    @Test void uniquenessIsNormalizedAndEnforcedOnUpdateAndAtDatabaseBoundary() throws Exception {
        String email=email(); register(email);
        mvc.perform(post("/api/auth/register").header("X-Baobab-Tenant","default").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(registration(email.toUpperCase(Locale.ROOT)))))
                .andExpect(status().isConflict());
        TenantContext.runAs(TenantContext.system("default"),()->{
            User another=new User(); another.setEmail(email()); another.setFirstName("Other"); users.save(another);
            another.setEmail(email);
            assertThatThrownBy(()->users.save(another)).isInstanceOf(BaobabValidationException.class);
        });
        assertThatThrownBy(()->jdbc.update("UPDATE tabUser SET email=? WHERE name='developer@baobab.local'",email)).isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void interactiveLoginAndApiAccessAreIndependentAndSecretsNeverReappear() throws Exception {
        String email=email(); register(email);
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("username",email,"password","A-strong-test-passphrase!")))).andExpect(status().isOk());
        mvc.perform(put("/api/document/User/"+email).header("Authorization",ADMIN).contentType(MediaType.APPLICATION_JSON).content("{\"login_enabled\":false}")).andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("username",email,"password","A-strong-test-passphrase!")))).andExpect(status().isUnauthorized());
        String response=mvc.perform(post("/api/users/"+email+"/api-credentials").header("Authorization",ADMIN).header("X-Baobab-Tenant","default"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn().getResponse().getContentAsString();
        var pair=mapper.readTree(response);
        assertThat(pair.get("clientId").asString("")).matches("bbk_[A-Za-z0-9_-]{16}");
        assertThat(pair.get("clientSecret").asString("")).matches("bbs_[A-Za-z0-9_-]{27}");
        String history=mvc.perform(get("/api/audit/document/User/"+email+"/versions").header("Authorization",ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(history).contains("client_auth_enabled").doesNotContain(pair.get("clientSecret").asString(""),"$2a$","$2b$");
        String client="Basic "+Base64.getEncoder().encodeToString((pair.get("clientId").asString("")+":"+pair.get("clientSecret").asString("")).getBytes(StandardCharsets.UTF_8));
        mvc.perform(get("/api/document/Project").header("Authorization",client)).andExpect(status().isForbidden());
        mvc.perform(get("/api/document/User/"+email).header("Authorization",ADMIN)).andExpect(status().isOk())
                .andExpect(jsonPath("$.client_secret").doesNotExist()).andExpect(jsonPath("$.client_secret_hash").doesNotExist());
        var rotated=mapper.readTree(mvc.perform(post("/api/users/"+email+"/api-credentials").header("Authorization",ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(rotated.get("clientId").asString("")).isEqualTo(pair.get("clientId").asString(""));
        assertThat(rotated.get("clientSecret").asString("")).isNotEqualTo(pair.get("clientSecret").asString(""));
        mvc.perform(get("/api/document/Project").header("Authorization",client)).andExpect(status().isUnauthorized());
    }
    @Test void emailRemainsThePrimaryNameAndRenamingKeepsTheSameIdentityAndPassword() throws Exception {
        String previous=email(),next=email();
        String original=register(previous);
        var changed=mvc.perform(put("/api/document/User/"+previous).header("Authorization",ADMIN).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email",next))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value(next)).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(changed).get("id").asString("")).isEqualTo(mapper.readTree(original).get("id").asString(""));
        assertThat(jdbc.queryForObject("SELECT name FROM tabUser WHERE email=?",String.class,next)).isEqualTo(next);
        mvc.perform(get("/api/document/User/"+previous).header("Authorization",ADMIN)).andExpect(status().isNotFound());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("username",next,"password","A-strong-test-passphrase!")))).andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("username",previous,"password","A-strong-test-passphrase!")))).andExpect(status().isUnauthorized());
    }
    @Test void callerCannotForgeProviderBindingAndTenantCannotBeSelectedThroughEnrollmentBody() throws Exception {
        String email=email();register(email);
        mvc.perform(put("/api/document/User/"+email).header("Authorization",ADMIN).contentType(MediaType.APPLICATION_JSON).content("{\"identity_source\":\"ad\",\"external_id\":\"forged\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.identity_source").value("local"));
        var body=new LinkedHashMap<>(registration(email()));body.put("tenantId","other");
        mvc.perform(post("/api/auth/register").header("X-Baobab-Tenant","default").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andExpect(status().isForbidden());
        mvc.perform(post("/api/users/sync").header("Authorization",ADMIN)).andExpect(status().isNotImplemented());
    }
}
