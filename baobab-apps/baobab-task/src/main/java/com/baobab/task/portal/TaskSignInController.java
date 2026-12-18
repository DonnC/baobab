package com.baobab.task.portal;

import com.baobab.core.Baobab;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Tells the portal's sign-in page whether it can offer "Sign in with Baobab": when an administrator has added a
 * Connected App named "Task operations".
 */
@RestController
public class TaskSignInController {

    private static final String PATH = "/api/task/portal/sign-in";
    private static final String APP_NAME = "Task operations";

    @GetMapping(PATH)
    public Map<String, Object> options() {
        if (!Baobab.connectedApps().enabled()) {
            return Map.of();
        }
        return Baobab.asSystem(() -> Baobab.list("ConnectedApp", Map.of("app_name", APP_NAME, "enabled", true), 1)).stream()
                .findFirst().map(app -> Map.of("client_id", app.fieldValue("client_id"))).orElse(Map.of());
    }

    /** Nobody is signed in yet when the sign-in page asks. */
    @Configuration
    static class OpenToEveryone {
        @Bean
        @Order(0)
        SecurityFilterChain taskSignInOptions(HttpSecurity http) throws Exception {
            return http.securityMatcher(PATH).authorizeHttpRequests(requests -> requests.anyRequest().permitAll()).build();
        }
    }
}
