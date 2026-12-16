package com.baobab.server.api;

import com.baobab.core.security.TenantContext;
import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** An app opens a narrow public route with its own filter chain; everything else stays protected. */
@SpringBootTest(classes = {BaobabServerApplication.class, BaobabGuestRouteIntegrationTest.GuestRoute.class},
        properties = {"baobab.security.development-actor-auth-enabled=false", "spring.ai.mcp.server.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabGuestRouteIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Configuration
    static class GuestRoute {
        @Bean
        @Order(0)
        SecurityFilterChain guestRoutes(HttpSecurity http) throws Exception {
            return http.securityMatcher("/api/guest/**")
                    .csrf(AbstractHttpConfigurer::disable)
                    .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                    .build();
        }

        @Bean
        GuestController guestController() {
            return new GuestController();
        }
    }

    @RestController
    static class GuestController {
        @PostMapping("/api/guest/enquiry")
        Map<String, Object> submit() {
            var execution = TenantContext.requireCurrent();
            return Map.of("tenant", execution.tenantId(), "actor", execution.userId());
        }
    }

    @Test
    void anAppRouteCanBePublicAndRunsAsAnonymousInATenant() throws Exception {
        mockMvc.perform(post("/api/guest/enquiry"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenant").value("default"))
                .andExpect(jsonPath("$.actor").value("anonymous"));
    }

    @Test
    void openingOneRouteLeavesEveryOtherRouteProtected() throws Exception {
        mockMvc.perform(get("/api/document/User")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/guestbook")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/mcp").contentType("application/json").content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
                .andExpect(status().is4xxClientError());
    }
}
