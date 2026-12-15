package com.baobab.server.config;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.context.BaobabLocal;
import com.baobab.core.security.BaobabSecurityContextHolder;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabTokenAuthenticator;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.server.auth.BaobabSessionCookie;
import com.baobab.server.auth.BaobabSessionStore;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            FastApiAuthFilter fastApiAuthFilter,
            com.baobab.server.auth.LoginRateLimiter loginRateLimiter,
            com.baobab.server.portal.PortalRegistry portals,
            AuthenticationEntryPoint authenticationEntryPoint,
            AccessDeniedHandler accessDeniedHandler) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .headers(headers -> headers.frameOptions(frameOptions -> frameOptions.sameOrigin()))
                .authorizeHttpRequests(auth -> auth
                        // An async dispatch only finishes a response, such as a server-sent event stream, whose
                        // request was already authorized; the security context is not present on that dispatch.
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC).permitAll()
                        .requestMatchers(portals).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/api/auth/**", "/api/branding", "/api/web-pages/public/**", "/h2-console/**", "/files/public/**").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(fastApiAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new com.baobab.server.auth.LoginRateLimitFilter(loginRateLimiter), FastApiAuthFilter.class);

        return http.build();
    }

    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint(ObjectMapper objectMapper) {
        return (request, response, authException) -> writeError(
                objectMapper,
                request,
                response,
                401,
                "Unauthorized",
                "Authentication is required for this request.",
                "ERR-AUTH-001");
    }

    @Bean
    public AccessDeniedHandler accessDeniedHandler(ObjectMapper objectMapper) {
        return (request, response, accessDeniedException) -> writeError(
                objectMapper,
                request,
                response,
                403,
                "Forbidden",
                accessDeniedException.getMessage() != null && !accessDeniedException.getMessage().isBlank()
                        ? accessDeniedException.getMessage()
                        : new BaobabPermissionDeniedException("You are not allowed to perform this action.").getMessage(),
                "ERR-AUTH-002");
    }

    @Bean
    public FastApiAuthFilter fastApiAuthFilter(BaobabSecurityService securityService,
            BaobabSessionStore sessions,
            org.springframework.beans.factory.ObjectProvider<BaobabTokenAuthenticator> tokenAuthenticators,
            com.baobab.server.portal.PortalRegistry portals,
            @Value("${baobab.security.development-actor-auth-enabled:false}") boolean developmentActorAuthEnabled) {
        // Resolved per request: installed apps register their authenticators after startup.
        return new FastApiAuthFilter(securityService, developmentActorAuthEnabled, sessions,
                () -> tokenAuthenticators.orderedStream().toList(), portals);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    public static class FastApiAuthFilter extends OncePerRequestFilter {
        private static final RequestMatcher H2_CONSOLE_MATCHER = PathPatternRequestMatcher.pathPattern("/h2-console/**");
        /** All a session may call while its password must be changed. */
        private static final Set<String> PASSWORD_CHANGE_ALLOWED = Set.of("/api/auth/password", "/api/auth/me", "/api/auth/logout", "/api/branding");

        static boolean passwordChangeRequired(BaobabAuthenticatedUser identity) {
            return Boolean.TRUE.equals(identity.metadata().get(com.baobab.server.auth.LocalBaobabCredentials.PASSWORD_CHANGE_REQUIRED));
        }
        private final BaobabSecurityService securityService;
        private final boolean developmentActorAuthEnabled;
        private final BaobabSessionStore sessions;
        private final java.util.function.Supplier<java.util.List<BaobabTokenAuthenticator>> tokenAuthenticators;
        /** Desk's and the portals' own files, which need no sign-in: the page that changes the password is one of them. */
        private final RequestMatcher publicPages;

        public FastApiAuthFilter(BaobabSecurityService securityService) {
            this(securityService, false);
        }

        public FastApiAuthFilter(BaobabSecurityService securityService, boolean developmentActorAuthEnabled) {
            this(securityService, developmentActorAuthEnabled, null);
        }

        public FastApiAuthFilter(BaobabSecurityService securityService, boolean developmentActorAuthEnabled, BaobabSessionStore sessions) {
            this(securityService, developmentActorAuthEnabled, sessions, java.util.List::of, request -> false);
        }

        public FastApiAuthFilter(BaobabSecurityService securityService, boolean developmentActorAuthEnabled,
                BaobabSessionStore sessions,
                java.util.function.Supplier<java.util.List<BaobabTokenAuthenticator>> tokenAuthenticators,
                RequestMatcher publicPages) {
            this.securityService = securityService;
            this.developmentActorAuthEnabled = developmentActorAuthEnabled;
            this.sessions = sessions;
            this.tokenAuthenticators = tokenAuthenticators;
            this.publicPages = publicPages;
        }

        /** A bearer token Baobab did not issue, checked by the app's authenticators in order. */
        private BaobabAuthenticatedUser authenticateForeignToken(String token, String tenant) {
            for (BaobabTokenAuthenticator authenticator : tokenAuthenticators.get()) {
                java.util.Optional<BaobabAuthenticatedUser> user = authenticator.authenticate(token, tenant);
                if (user.isPresent()) {
                    return tenant.equals(user.get().tenantId()) ? user.get() : null;
                }
            }
            return null;
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return H2_CONSOLE_MATCHER.matches(request) || request.getRequestURI().equals("/actuator/health")
                    || request.getRequestURI().startsWith("/actuator/health/");
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                FilterChain filterChain)
                throws ServletException, IOException {

            String requestedTenant = request.getHeader(BaobabConstants.HEADER_TENANT);
            if (requestedTenant == null || requestedTenant.isBlank()) {
                requestedTenant = request.getParameter(BaobabConstants.FileStorage.QUERY_PARAM_TENANT);
            }
            String requestedActor = request.getHeader(BaobabConstants.HEADER_ACTOR);
            String authHeader = request.getHeader("Authorization");
            String clientIdHeader = request.getHeader(BaobabConstants.HEADER_CLIENT_ID);
            String clientSecretHeader = request.getHeader(BaobabConstants.HEADER_CLIENT_SECRET);
            String effectiveTenant = requestedTenant != null && !requestedTenant.isBlank()
                    ? requestedTenant
                    : BaobabConstants.DEFAULT_TENANT;

            // Login is anonymous, never a trusted development actor. Tenant remains framework-managed.
            if (java.util.Set.of("/api/auth/login", "/api/auth/register", "/api/auth/verification/start", "/api/auth/verification/complete").contains(request.getRequestURI().substring(request.getContextPath().length()))) {
                TenantContext.setCurrent(new TenantExecution(effectiveTenant, "anonymous", Set.of(), false));
                try { filterChain.doFilter(request, response); }
                finally { BaobabSecurityContextHolder.clear(); TenantContext.clear(); BaobabLocal.clear(); SecurityContextHolder.clearContext(); }
                return;
            }
            BaobabAuthenticatedUser identity = null;
            boolean bearer = authHeader != null && authHeader.startsWith("Bearer ");
            boolean noCredentials = authHeader == null && clientIdHeader == null && clientSecretHeader == null;
            String sessionToken = bearer ? authHeader.substring(7)
                    : noCredentials && sessions != null ? BaobabSessionCookie.read(request).orElse(null) : null;
            if (sessionToken != null && sessions != null && clientIdHeader == null && clientSecretHeader == null) {
                try { identity = sessions.resolve(sessionToken, effectiveTenant).orElse(null); }
                catch (RuntimeException exception) {
                    writeError(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), request, response, 503, "Service Unavailable", "Authentication is temporarily unavailable", "ERR-AUTH-003");
                    return;
                }
            }
            boolean ownSession = identity != null;
            if (bearer && identity == null) {
                try { identity = authenticateForeignToken(sessionToken, effectiveTenant); }
                catch (RuntimeException rejected) { identity = null; }
            }
            if (bearer && identity == null) {
                writeError(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), request, response, 401, "Unauthorized", "Invalid or expired session", "ERR-AUTH-001");
                return;
            }
            // An expired cookie is ignored, so public pages still load; protected ones answer 401.
            if (!bearer && identity != null
                    && !BaobabSessionCookie.allowsCookieAuthentication(request, BaobabConstants.HEADER_TENANT)) {
                writeError(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), request, response, 403, "Forbidden", "Cross-site request refused", "ERR-AUTH-004");
                return;
            }
            MachineClientCredentials machineClient = resolveMachineClientCredentials(authHeader, clientIdHeader, clientSecretHeader);
            boolean credentialsSupplied = authHeader != null || clientIdHeader != null || clientSecretHeader != null;
            if (credentialsSupplied && machineClient == null && identity == null) {
                writeError(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), request, response, 401, "Unauthorized",
                        "Credentials are incomplete, malformed or unsupported.", "ERR-AUTH-001");
                return;
            }
            if (machineClient == null && identity == null && !developmentActorAuthEnabled) {
                // Public endpoints remain anonymous; actor headers are never proof of identity.
                TenantContext.setCurrent(new TenantExecution(effectiveTenant, "anonymous", Set.of(), false));
                try {
                    filterChain.doFilter(request, response);
                } finally {
                    BaobabSecurityContextHolder.clear();
                    TenantContext.clear();
                    BaobabLocal.clear();
                    SecurityContextHolder.clearContext();
                }
                return;
            }
            BaobabSecuritySnapshot snapshot;
            String effectiveActor;
            if (identity != null) {
                snapshot = securityService.resolveAuthenticatedUserSnapshot(identity);
                if (!BaobabSecurityService.isActiveUser(snapshot) || (ownSession && !securityService.isInteractiveLoginEnabled(identity))) {
                    // Disabling a user ends their sessions at once, not when the token expires.
                    sessions.revoke(sessionToken);
                    writeError(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), request, response, 401, "Unauthorized", "Invalid or expired session", "ERR-AUTH-001");
                    return;
                }
                if (ownSession && passwordChangeRequired(identity) && !PASSWORD_CHANGE_ALLOWED.contains(
                        request.getRequestURI().substring(request.getContextPath().length())) && !publicPages.matches(request)) {
                    writeError(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), request, response, 403, "Forbidden", "Choose a new password to continue.", "ERR-AUTH-005");
                    return;
                }
                effectiveActor = identity.username();
            } else if (machineClient != null) {
                snapshot = securityService.resolveMachineClientSnapshotCached(
                                effectiveTenant,
                                machineClient.clientId(),
                                machineClient.clientSecret())
                        .orElse(null);
                if (snapshot == null) {
                    writeError(
                            tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(),
                            request,
                            response,
                            401,
                            "Unauthorized",
                            "Machine-client credentials are invalid.",
                            "ERR-AUTH-001");
                    return;
                }
                effectiveActor = snapshot.currentUser().email();
            } else {
                effectiveActor = requestedActor != null && !requestedActor.isBlank()
                        ? requestedActor
                        : BaobabConstants.DEFAULT_ACTOR;
                snapshot = securityService.resolveSnapshot(effectiveTenant, effectiveActor, false);
            }

            com.baobab.core.audit.AuditExecutionContext.identity(effectiveTenant,effectiveActor,
                    machineClient != null ? com.baobab.core.audit.AuditActorKind.MACHINE : identity != null ? com.baobab.core.audit.AuditActorKind.USER : com.baobab.core.audit.AuditActorKind.DEVELOPMENT);
            List<String> roles = snapshot.roles();

            BaobabLocal.setContext(BaobabLocal.Context.builder()
                    .userName(snapshot.currentUser().displayName())
                    .userEmail(snapshot.currentUser().email())
                    .tenantId(effectiveTenant)
                    .roles(roles)
                    .build());
            TenantContext.setCurrent(new TenantExecution(
                    effectiveTenant,
                    effectiveActor,
                    Set.copyOf(roles),
                    false));
            BaobabSecurityContextHolder.set(snapshot);
            if (identity != null) identity = new BaobabAuthenticatedUser(identity.id(), identity.username(),
                    identity.email(), identity.displayName(), identity.tenantId(), Set.copyOf(roles), identity.metadata());
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(
                            identity == null ? effectiveActor : identity,
                            null,
                            roles.stream().map(SimpleGrantedAuthority::new).toList()));

            try {
                filterChain.doFilter(request, response);
            } finally {
                BaobabSecurityContextHolder.clear();
                TenantContext.clear();
                BaobabLocal.clear();
                SecurityContextHolder.clearContext();
            }
        }

        private MachineClientCredentials resolveMachineClientCredentials(
                String authorizationHeader,
                String clientIdHeader,
                String clientSecretHeader) {
            if (clientIdHeader != null && !clientIdHeader.isBlank()
                    && clientSecretHeader != null && !clientSecretHeader.isBlank()) {
                return new MachineClientCredentials(clientIdHeader.trim(), clientSecretHeader.trim());
            }
            if (authorizationHeader == null || !authorizationHeader.startsWith("Basic ")) {
                return null;
            }
            try {
                String decoded = new String(
                        Base64.getDecoder().decode(authorizationHeader.substring("Basic ".length()).trim()),
                        StandardCharsets.UTF_8);
                int separator = decoded.indexOf(':');
                if (separator <= 0 || separator == decoded.length() - 1) {
                    return null;
                }
                return new MachineClientCredentials(
                        decoded.substring(0, separator).trim(),
                        decoded.substring(separator + 1).trim());
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }

        private record MachineClientCredentials(String clientId, String clientSecret) {
        }
    }

    private static void writeError(
            ObjectMapper objectMapper,
            HttpServletRequest request,
            HttpServletResponse response,
            int status,
            String error,
            String message,
            String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        objectMapper.writeValue(response.getWriter(), Map.of(
                "timestamp", Instant.now().toString(),
                "status", status,
                "error", error,
                "message", message,
                "path", request.getRequestURI(),
                "code", code));
    }
}
