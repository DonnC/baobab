package com.baobab.server.config;

import com.baobab.core.context.BaobabLocal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class BaobabSecurityConfiguration {

    @Bean
    public org.springframework.security.access.expression.method.MethodSecurityExpressionHandler methodSecurityExpressionHandler(
            com.baobab.core.security.BaobabPermissionEvaluator permissionEvaluator) {
        org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler expressionHandler = new org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler();
        expressionHandler.setPermissionEvaluator(permissionEvaluator);
        return expressionHandler;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/**", "/baobab-ws/**").permitAll()
                        .anyRequest().authenticated())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new FastApiAuthFilter(), UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /**
     * Placeholder filter for communicating with the FastAPI Org AD service.
     */
    public static class FastApiAuthFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                FilterChain filterChain)
                throws ServletException, IOException {

            // TODO: In Milestone B, this will call the FastAPI service to verify the token.
            // For now, we populate a dummy context so the app remains functional.

            String requestedTenant = request.getHeader("X-Baobab-Tenant");
            String requestedActor = request.getHeader("X-Baobab-Actor");
            String authHeader = request.getHeader("Authorization");

            List<String> roles = List.of("System Manager");
            BaobabLocal.setContext(BaobabLocal.Context.builder()
                    .userId(1001L)
                    .userName(requestedActor != null ? requestedActor : "Developer John")
                    .userEmail((requestedActor != null ? requestedActor : "john") + "@baobab.io")
                    .branch("Head Office")
                    .manager("Senior Architect")
                    .tenantId(requestedTenant != null ? requestedTenant : "dev-tenant")
                    .orgId("org-123")
                    .roles(roles)
                    .build());
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(
                            requestedActor != null ? requestedActor : "developer",
                            authHeader,
                            roles.stream().map(SimpleGrantedAuthority::new).toList()));

            try {
                filterChain.doFilter(request, response);
            } finally {
                BaobabLocal.clear();
                SecurityContextHolder.clearContext();
            }
        }
    }
}
