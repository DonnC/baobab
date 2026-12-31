package com.baobab.server.config;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.security.BaobabPermissionEvaluator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabTokenAuthenticator;
import com.baobab.server.api.BaobabProblem;
import com.baobab.server.auth.ApiCredentials;
import com.baobab.server.auth.BaobabAuthenticationGateway;
import com.baobab.server.auth.BaobabSessionIdResolver;
import com.baobab.server.auth.BaobabSessionProperties;
import com.baobab.server.auth.BaobabSignIn;
import com.baobab.server.auth.LoginRateLimitFilter;
import com.baobab.server.auth.LoginRateLimiter;
import com.baobab.server.auth.SignInAuthenticationProvider;
import com.baobab.server.portal.PortalRegistry;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AuthenticationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.web.cors.CorsConfiguration;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Who a request comes from and what it may reach.
 *
 * <p>A browser signs in once and keeps a Spring Session; its changes carry Spring's CSRF token. Machine clients and
 * apps' tokens identify each request themselves. {@link BaobabRequestContextFilter} then runs the request with that
 * user's workspace and permissions.</p>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class BaobabSecurityConfiguration {
    /** Lets {@code @BaobabCan(document, action, record)} and annotations built on it fill their placeholders. */
    @Bean
    static org.springframework.security.core.annotation.AnnotationTemplateExpressionDefaults baobabAnnotationTemplates() {
        return new org.springframework.security.core.annotation.AnnotationTemplateExpressionDefaults();
    }


    private static final Set<String> SIGN_IN_PATHS = Set.of("/api/auth/login", "/api/auth/register",
            "/api/auth/verification/start", "/api/auth/verification/complete",
            "/api/auth/password/forgot", "/api/auth/password/reset");
    private static final RequestMatcher SIGN_IN_REQUESTS =
            request -> SIGN_IN_PATHS.contains(BaobabRequestContextFilter.path(request));
    private static final RequestMatcher H2_CONSOLE = PathPatternRequestMatcher.pathPattern("/h2-console/**");
    /** They work out the workspace and user themselves; see {@code com.baobab.server.sso}. */
    private static final RequestMatcher SSO_PAGES = PathPatternRequestMatcher.pathPattern("/sso/**");
    private static final RequestMatcher HEALTH = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern("/actuator/health"), PathPatternRequestMatcher.pathPattern("/actuator/health/**"));

    @Bean
    public MethodSecurityExpressionHandler methodSecurityExpressionHandler(BaobabPermissionEvaluator permissionEvaluator) {
        DefaultMethodSecurityExpressionHandler expressionHandler = new DefaultMethodSecurityExpressionHandler();
        expressionHandler.setPermissionEvaluator(permissionEvaluator);
        return expressionHandler;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            BaobabSecurityService security,
            ObjectProvider<BaobabTokenAuthenticator> tokenAuthenticators,
            ObjectProvider<com.baobab.server.auth.LoginRateLimiter> limits,
            ObjectProvider<com.baobab.server.auth.SignInEvents> signInEvents,
            BaobabRequestContextFilter requestContext,
            LoginRateLimiter loginRateLimiter,
            PortalRegistry portals,
            ObjectMapper mapper,
            CookieCsrfTokenRepository csrfTokens,
            AuthenticationEntryPoint authenticationEntryPoint,
            AccessDeniedHandler accessDeniedHandler,
            @Value("${baobab.security.allowed-origins:}") List<String> allowedOrigins) throws Exception {
        http
                .cors(cors -> cors.configurationSource(request -> otherSites(allowedOrigins)))
                .csrf(csrf -> csrf.spa().csrfTokenRepository(csrfTokens)
                        .requireCsrfProtectionMatcher(BaobabSecurityConfiguration::needsCsrfToken))
                .headers(headers -> headers.frameOptions(frameOptions -> frameOptions.sameOrigin()))
                .authorizeHttpRequests(auth -> auth
                        // An async dispatch only finishes a response, such as a server-sent event stream, whose
                        // request was already authorized; the security context is not present on that dispatch.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers(portals, HEALTH, H2_CONSOLE).permitAll()
                        .requestMatchers("/api/auth/**", "/api/branding", "/api/web-pages/public/**", "/files/public/**").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                // Desk and the portals have their own sign-in and sign-out, through /api/auth.
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .addFilterBefore(new LoginRateLimitFilter(loginRateLimiter, SIGN_IN_REQUESTS), SecurityContextHolderFilter.class)
                .addFilterBefore(apiCredentialsFilter(security, tokenAuthenticators, mapper, limits.getIfAvailable(), signInEvents.getIfAvailable()), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(requestContext, AuthorizationFilter.class);
        return http.build();
    }

    /**
     * Part of the chain above. As a filter of its own it also runs after an app's chains, so a route an app opens has
     * a workspace and a user too.
     */
    @Bean
    BaobabRequestContextFilter baobabRequestContextFilter(BaobabSecurityService security, ObjectMapper mapper,
            BaobabSessionProperties sessions, PortalRegistry portals,
            @Value("${baobab.security.development-actor-auth-enabled:false}") boolean developmentActorEnabled,
            org.springframework.core.env.Environment environment,
            com.baobab.core.settings.BaobabSettingsProvider settings) {
        requireLoopbackForDevelopmentSwitches(environment, developmentActorEnabled);
        return new BaobabRequestContextFilter(security, mapper, sessions.maxLifetime(), developmentActorEnabled,
                SIGN_IN_REQUESTS, portals, new OrRequestMatcher(HEALTH, H2_CONSOLE, SSO_PAGES), settings);
    }

    /**
     * The development sign-in headers let any caller act as anyone, and the H2 console runs any SQL. Both are refused
     * unless the server listens on this machine only (or under the test profile, which has no listener), so a single
     * stray setting on a real server cannot open them to the network.
     */
    static void requireLoopbackForDevelopmentSwitches(org.springframework.core.env.Environment environment, boolean actorHeaders) {
        // The framework strategy trusts X-Forwarded-For from anyone, so a caller would choose the address that
        // sign-in limits count. Native reads it only from server.tomcat.remoteip.internal-proxies.
        if ("framework".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy", "").trim())) {
            throw new IllegalStateException("server.forward-headers-strategy=framework trusts forwarded headers from any caller. "
                    + "Use native and list your proxy in server.tomcat.remoteip.internal-proxies.");
        }
        boolean console = environment.getProperty("spring.h2.console.enabled", Boolean.class, false);
        if (!actorHeaders && !console) return;
        if (java.util.Arrays.asList(environment.getActiveProfiles()).contains("test")) return;
        String address = environment.getProperty("server.address", "").trim();
        boolean loopback = address.equals("127.0.0.1") || address.equals("::1") || address.equals("localhost")
                || address.startsWith("127.");
        if (!loopback) {
            throw new IllegalStateException((actorHeaders ? "baobab.security.development-actor-auth-enabled" : "spring.h2.console.enabled")
                    + " is on, but the server listens on " + (address.isEmpty() ? "every address" : address)
                    + ". These development switches are only allowed with server.address=127.0.0.1. Turn them off for a real server.");
        }
    }

    /** Pages on other sites may call the API with a token of their own, never with this site's cookie. */
    private static CorsConfiguration otherSites(List<String> allowedOrigins) {
        if (allowedOrigins.isEmpty()) {
            return null;
        }
        CorsConfiguration open = new CorsConfiguration();
        open.setAllowedOrigins(allowedOrigins);
        open.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        open.setAllowedHeaders(List.of(CorsConfiguration.ALL));
        return open;
    }

    private static AuthenticationFilter apiCredentialsFilter(BaobabSecurityService security,
            ObjectProvider<BaobabTokenAuthenticator> tokenAuthenticators, ObjectMapper mapper, LoginRateLimiter limits,
            com.baobab.server.auth.SignInEvents signInEvents) {
        ApiCredentials credentials = new ApiCredentials(security, () -> tokenAuthenticators.orderedStream().toList(), limits);
        credentials.events(signInEvents);
        AuthenticationFilter filter = new AuthenticationFilter(credentials, credentials);
        // A token sign-in returned names a session, which Spring Session has found by now.
        filter.setRequestMatcher(request -> BaobabSessionIdResolver.hasCredentials(request)
                && !SIGN_IN_REQUESTS.matches(request) && request.getSession(false) == null);
        filter.setSuccessHandler((request, response, authentication) -> { });
        filter.setFailureHandler((request, response, refused) -> BaobabProblem.write(mapper, request, response,
                HttpStatus.UNAUTHORIZED, refused.getMessage(), BaobabErrors.SIGNED_OUT));
        return filter;
    }

    /**
     * Only a browser's session cookie can be abused from another site: it is the one credential a browser adds by
     * itself. Signing in takes a JSON body, which another site cannot send.
     */
    private static boolean needsCsrfToken(HttpServletRequest request) {
        return CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request)
                && !BaobabSessionIdResolver.hasCredentials(request)
                && !SIGN_IN_REQUESTS.matches(request) && !H2_CONSOLE.matches(request)
                && request.getCookies() != null
                && Stream.of(request.getCookies()).map(Cookie::getName).anyMatch(BaobabSessionIdResolver.COOKIE::equals);
    }

    @Bean
    public CookieCsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieCustomizer(cookie -> cookie.sameSite("Lax"));
        return repository;
    }

    @Bean
    public BaobabSignIn baobabSignIn(BaobabAuthenticationGateway gateway, LoginRateLimiter limits, BaobabSecurityService security,
            ObjectMapper mapper, CookieCsrfTokenRepository csrfTokens, FindByIndexNameSessionRepository<? extends Session> sessions,
            ApplicationEventPublisher events, com.baobab.server.auth.SignInEvents signInEvents) {
        AuthenticationManager people = new ProviderManager(new SignInAuthenticationProvider(gateway, limits, security, mapper, signInEvents));
        return new BaobabSignIn(people, csrfTokens, sessions, events, signInEvents);
    }

    @Bean
    public com.baobab.server.auth.SignInEvents signInEvents(ApplicationEventPublisher events,
            org.springframework.beans.factory.ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meters) {
        return new com.baobab.server.auth.SignInEvents(events, meters);
    }

    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint(ObjectMapper mapper) {
        return (request, response, refused) -> BaobabProblem.write(mapper, request, response, HttpStatus.UNAUTHORIZED,
                "Authentication is required for this request.", BaobabErrors.SIGNED_OUT);
    }

    @Bean
    public AccessDeniedHandler accessDeniedHandler(ObjectMapper mapper) {
        return (request, response, refused) -> {
            if (refused instanceof CsrfException) {
                BaobabProblem.write(mapper, request, response, HttpStatus.FORBIDDEN,
                        "The request did not come from a signed-in page. Reload and try again.", BaobabErrors.STALE_PAGE);
                return;
            }
            String detail = refused.getMessage() != null && !refused.getMessage().isBlank()
                    ? refused.getMessage() : "You are not allowed to perform this action.";
            BaobabProblem.write(mapper, request, response, HttpStatus.FORBIDDEN, detail, BaobabErrors.NOT_ALLOWED);
        };
    }

    /** Spring's default, which names the algorithm in each hash. Hashes from before that are plain BCrypt. */
    @Bean
    public PasswordEncoder passwordEncoder() {
        DelegatingPasswordEncoder encoder = (DelegatingPasswordEncoder) PasswordEncoderFactories.createDelegatingPasswordEncoder();
        encoder.setDefaultPasswordEncoderForMatches(new BCryptPasswordEncoder());
        return encoder;
    }
}
