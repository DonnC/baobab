package com.baobab.server.sso;

import com.baobab.core.audit.AuditFields;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.generator.BaobabMigrationService;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSignInClaims;
import com.baobab.core.security.BaobabSignInPages;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.auth.BaobabSessionProperties;
import com.baobab.server.auth.LoginRateLimiter;
import com.baobab.server.branding.BrandingService;
import com.nimbusds.jose.jwk.source.JWKSource;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.ClientSecretAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.OAuth2AuthorizationServerConfiguration;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcLogoutAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.oidc.web.authentication.OidcLogoutAuthenticationSuccessHandler;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.security.SpringSessionBackedSessionRegistry;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;

/**
 * Baobab as the place other applications send people to sign in: Spring Authorization Server with OpenID Connect, over
 * the Connected App documents, the deployment's own sign-in and Baobab's pages.
 */
@Configuration
@EnableConfigurationProperties(SsoProperties.class)
public class SsoConfiguration {

    /** Where an application's request waits, in the session, while the person signs in. */
    static RequestCache pendingRequests() {
        HttpSessionRequestCache requests = new HttpSessionRequestCache();
        requests.setRequestMatcher(PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/**"));
        requests.setMatchingRequestParameterName(null);
        return requests;
    }

    /** The database, once it has the tables of this package. */
    record SsoTables(JdbcTemplate jdbc) { }

    @Configuration
    @ConditionalOnProperty(name = "baobab.security.sso.enabled", matchIfMissing = true)
    static class Enabled {

        /** Applications, not people, call these, some of them from a page of their own. */
        private static final List<String> CALLED_BY_APPS = List.of("/oauth2/token", "/oauth2/revoke", "/oauth2/jwks", "/userinfo",
                "/.well-known/openid-configuration", "/.well-known/oauth-authorization-server");

        @Bean
        SsoTables ssoTables(DataSource dataSource, JdbcTemplate jdbc) {
            new BaobabMigrationService(dataSource).executeClasspathMigrationIfChanged("framework:sso",
                    "com/baobab/server/sso/sso-changelog.xml", SsoConfiguration.class.getClassLoader());
            return new SsoTables(jdbc);
        }

        @Bean
        ConnectedAppClients connectedAppClients(ConnectedAppService apps, SsoProperties settings) {
            return new ConnectedAppClients(apps, settings);
        }

        @Bean
        SsoPeople ssoPeople(BaobabSecurityService security, ObjectMapper mapper,
                DocumentService<BaobabDocument> documents) {
            return new SsoPeople(security, mapper, documents);
        }

        @Bean
        SigningKeys ssoSigningKeys(SsoTables tables, BaobabSecrets secrets, SsoProperties settings) {
            return new SigningKeys(tables.jdbc(), secrets, Clock.systemUTC(), SigningKeys.keptAfterwards(settings));
        }

        @Bean
        OAuth2AuthorizationService ssoAuthorizations(SsoTables tables, RegisteredClientRepository clients) {
            return new JdbcOAuth2AuthorizationService(tables.jdbc(), clients);
        }

        @Bean
        OAuth2AuthorizationConsentService ssoConsents(SsoTables tables, RegisteredClientRepository clients) {
            return new JdbcOAuth2AuthorizationConsentService(tables.jdbc(), clients);
        }

        @Bean
        SignOutNotices ssoSignOutNotices(SigningKeys keys, SsoProperties settings) {
            return new SignOutNotices(keys, settings);
        }

        @Bean
        AppSignIns appSignIns(SsoTables tables, ConnectedAppService apps, AuditRecorder audit, SigningKeys keys, SsoPeople people,
                SignOutNotices notices, ObjectProvider<OAuth2AuthorizationService> authorizations) {
            return new AppSignIns(tables.jdbc(), apps, audit, keys, people, notices, authorizations);
        }

        @Bean
        SsoClaims ssoClaims(ConnectedAppService apps, SsoPeople people, SigningKeys keys, ObjectProvider<BaobabSignInClaims> extra,
                ObjectMapper mapper, SsoProperties settings) {
            return new SsoClaims(apps, people, keys, extra.orderedStream().toList(), mapper, settings.apiAudience());
        }

        @Bean
        SsoAccessTokens ssoAccessTokens(SigningKeys keys, OAuth2AuthorizationService authorizations, ConnectedAppService apps, SsoPeople people,
                SsoProperties settings) {
            return new SsoAccessTokens(decoder(keys), authorizations, apps, people, settings.apiAudience());
        }

        @Bean
        SsoPageWriter ssoPageWriter(ObjectProvider<BaobabSignInPages> pages, BrandingService branding, ObjectMapper mapper) {
            return new SsoPageWriter(pages.getIfAvailable(SsoTemplates::new), branding, mapper);
        }

        /** Spring Session knows the sessions on every server, so signing out of an application finds the right one. */
        @Bean
        SessionRegistry sessionRegistry(FindByIndexNameSessionRepository<? extends Session> sessions) {
            return new SpringSessionBackedSessionRegistry<>(sessions);
        }

        @Bean
        @Order(1)
        SecurityFilterChain ssoFilterChain(HttpSecurity http, SsoProperties settings, SigningKeys keys, SsoClaims claims,
                ConnectedAppService apps, SsoPeople people, AppSignIns signIns, SsoPageWriter pages,
                BaobabSessionProperties sessions, CookieCsrfTokenRepository csrfTokens,
                LoginRateLimiter limits,
                PasswordEncoder passwords) throws Exception {
            AuthorizationServerSettings.Builder server = AuthorizationServerSettings.builder();
            if (StringUtils.hasText(settings.issuer())) {
                server.issuer(settings.issuer());
                URI issuer = URI.create(settings.issuer());
                boolean local = issuer.getHost() != null && List.of("localhost", "127.0.0.1", "[::1]").contains(issuer.getHost());
                if (!"https".equalsIgnoreCase(issuer.getScheme()) && !local) {
                    LoggerFactory.getLogger(SsoConfiguration.class).warn(
                            "baobab.security.sso.issuer is {}: applications check sign-ins against it, so outside a local test use an https address.",
                            settings.issuer());
                }
            }
            RequestCache cache = pendingRequests();
            http.setSharedObject(JWKSource.class, keys);
            http.oauth2AuthorizationServer(authorization -> {
                http.securityMatcher(new OrRequestMatcher(authorization.getEndpointsMatcher(),
                        PathPatternRequestMatcher.pathPattern("/sso/**"), PathPatternRequestMatcher.pathPattern("/oauth2/**")));
                authorization.authorizationServerSettings(server.build())
                        .clientAuthentication(clients -> clients.authenticationProviders(providers -> providers.forEach(provider -> {
                            if (provider instanceof ClientSecretAuthenticationProvider secrets) {
                                secrets.setPasswordEncoder(new OverlapSecrets(passwords));
                            }
                        })))
                        .authorizationEndpoint(endpoint -> endpoint.consentPage("/sso/consent")
                                .authorizationResponseHandler((request, response, granted) -> signedIn(request, response, granted, apps, signIns))
                                .errorResponseHandler((request, response, refused) -> refused(request, response, refused, pages, apps)))
                        .oidc(oidc -> oidc
                                // Server apps with a Sign-out Notice Address are told when someone's sign-in ends.
                                .providerConfigurationEndpoint(config -> config.providerConfigurationCustomizer(metadata -> metadata
                                        .claim("backchannel_logout_supported", true).claim("backchannel_logout_session_supported", false)))
                                .userInfoEndpoint(info -> info.userInfoMapper(context -> claims.userInfo(context.getAuthorization())))
                                .logoutEndpoint(logout -> logout.logoutResponseHandler(Enabled::signedOut)));
            });
            http.oauth2ResourceServer(resource -> resource.jwt(jwt -> jwt.decoder(decoder(keys))));
            http.authorizeHttpRequests(requests -> requests
                            .requestMatchers("/sso/login", "/sso/signed-out", "/sso/switch", "/sso/logout").permitAll()
                            .anyRequest().authenticated())
                    .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens))
                    .cors(cors -> cors.configurationSource(Enabled::openToApps))
                    .headers(headers -> headers.frameOptions(frames -> frames.deny()))
                    .requestCache(requests -> requests.requestCache(cache))
                    .logout(logout -> logout.disable())
                    .exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                            new LoginUrlAuthenticationEntryPoint("/sso/login"), new MediaTypeRequestMatcher(MediaType.TEXT_HTML)))
                    .addFilterAfter(new SsoSessionFilter(apps, people, sessions, cache, pages), CsrfFilter.class)
                    .addFilterBefore(new TokenGuessLimit(limits), SecurityContextHolderFilter.class);
            return http.build();
        }

        private static JwtDecoder decoder(SigningKeys keys) {
            return OAuth2AuthorizationServerConfiguration.jwtDecoder(keys);
        }

        /**
         * Any page may call these: they take a code or a token, never the cookie, so an answer holds nothing the
         * caller could not have asked for from its own server.
         */
        private static CorsConfiguration openToApps(HttpServletRequest request) {
            String path = request.getRequestURI().substring(request.getContextPath().length());
            if (!CALLED_BY_APPS.contains(path)) {
                return null;
            }
            CorsConfiguration open = new CorsConfiguration();
            open.addAllowedOrigin(CorsConfiguration.ALL);
            open.setAllowedMethods(List.of("GET", "POST"));
            open.setAllowedHeaders(List.of("Authorization", "Content-Type"));
            return open;
        }

        private static void signedIn(HttpServletRequest request, HttpServletResponse response, Authentication granted,
                ConnectedAppService apps, AppSignIns signIns) throws IOException {
            var answer = (OAuth2AuthorizationCodeRequestAuthenticationToken) granted;
            apps.byClientId(answer.getClientId()).ifPresent(app -> signIns.record(AuditFields.AUTH_APP_SIGN_IN, app,
                    ConnectedAppService.workspaceOf(app.getClientId()), ((Authentication) answer.getPrincipal()).getName(), AuditOutcome.COMPLETED));
            redirect(request, response, UriComponentsBuilder.fromUriString(answer.getRedirectUri())
                    .queryParam(OAuth2ParameterNames.CODE, answer.getAuthorizationCode().getTokenValue()), answer.getState());
        }

        private static void refused(HttpServletRequest request, HttpServletResponse response, AuthenticationException refused,
                SsoPageWriter pages, ConnectedAppService apps) throws IOException {
            var failure = (OAuth2AuthorizationCodeRequestAuthenticationException) refused;
            var asked = failure.getAuthorizationCodeRequestAuthentication();
            if (asked == null || !StringUtils.hasText(asked.getRedirectUri())) {
                // An address that is not registered must not be redirected to, so the person learns it here.
                String workspace = ConnectedAppService.workspaceOf(request.getParameter(OAuth2ParameterNames.CLIENT_ID));
                pages.message(request, response, workspace == null ? BaobabConstants.DEFAULT_TENANT : workspace, null, 400,
                        "Cannot continue", "The application sent a request Baobab cannot accept ("
                                + failure.getError().getErrorCode() + (failure.getError().getDescription() == null ? ""
                                : ": " + failure.getError().getDescription()) + ").");
                return;
            }
            UriComponentsBuilder back = UriComponentsBuilder.fromUriString(asked.getRedirectUri())
                    .queryParam(OAuth2ParameterNames.ERROR, failure.getError().getErrorCode());
            String reason = OAuth2ErrorCodes.INVALID_SCOPE.equals(failure.getError().getErrorCode())
                    ? apps.missingScopes(asked.getClientId(), request.getParameter(OAuth2ParameterNames.SCOPE)) : failure.getError().getDescription();
            if (StringUtils.hasText(reason)) {
                back.queryParam(OAuth2ParameterNames.ERROR_DESCRIPTION, encoded(reason));
            }
            redirect(request, response, back, asked.getState());
        }

        private static void signedOut(HttpServletRequest request, HttpServletResponse response, Authentication authentication)
                throws IOException, ServletException {
            var logout = (OidcLogoutAuthenticationToken) authentication;
            if (StringUtils.hasText(logout.getPostLogoutRedirectUri())) {
                new OidcLogoutAuthenticationSuccessHandler().onAuthenticationSuccess(request, response, authentication);
                return;
            }
            if (logout.isPrincipalAuthenticated()) {
                new SecurityContextLogoutHandler().logout(request, response, (Authentication) logout.getPrincipal());
            }
            response.sendRedirect(request.getContextPath() + "/sso/signed-out");
        }

        private static void redirect(HttpServletRequest request, HttpServletResponse response, UriComponentsBuilder target, String state)
                throws IOException {
            if (StringUtils.hasText(state)) {
                target.queryParam(OAuth2ParameterNames.STATE, encoded(state));
            }
            new DefaultRedirectStrategy().sendRedirect(request, response, target.build(true).toUriString());
        }

        private static String encoded(String value) {
            return UriUtils.encode(value, StandardCharsets.UTF_8);
        }
    }
}
