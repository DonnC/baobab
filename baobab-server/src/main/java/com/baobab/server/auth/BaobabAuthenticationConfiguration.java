package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticationProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authentication.BadCredentialsException;
import java.time.Clock;
import tools.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;

@Configuration
public class BaobabAuthenticationConfiguration {
    @Bean
    public BaobabAuthenticationGateway baobabAuthenticationGateway(ObjectProvider<AuthenticationManager> managers,
            ObjectProvider<BaobabAuthenticationProvider> customProviders,
            ObjectProvider<UserDetailsService> users, PasswordEncoder encoder, Environment deploymentEnvironment, ObjectMapper mapper,
            ObjectProvider<com.baobab.core.security.BaobabSecurityService> securityServices,
            ObjectProvider<LocalBaobabCredentials> localCredentials, ObjectProvider<BaobabIdentityUsers> identityUsers,
            ObjectProvider<org.springframework.transaction.PlatformTransactionManager> transactions, ObjectProvider<AdSettings> adSettings) {
        AdSettings savedSettings = adSettings.getIfAvailable();
        // Built again, from the settings as they are then, when saved sign-in settings are applied without a restart.
        return new BaobabAuthenticationGateway(customProviders, () -> provider(
                savedSettings == null ? deploymentEnvironment : savedSettings.environment(), managers, users, encoder, mapper,
                securityServices, localCredentials, identityUsers, transactions));
    }

    private static BaobabAuthenticationProvider provider(Environment environment, ObjectProvider<AuthenticationManager> managers,
            ObjectProvider<UserDetailsService> users, PasswordEncoder encoder, ObjectMapper mapper,
            ObjectProvider<com.baobab.core.security.BaobabSecurityService> securityServices,
            ObjectProvider<LocalBaobabCredentials> localCredentials, ObjectProvider<BaobabIdentityUsers> identityUsers,
            ObjectProvider<org.springframework.transaction.PlatformTransactionManager> transactions) {
        if (environment.getProperty("baobab.security.authentication.ad.enabled", Boolean.class, false))
            return new NativeAdAuthenticationProvider(environment, identityUsers.getObject(), securityServices.getObject(), localCredentials.getIfAvailable());
        String endpoint = environment.getProperty("baobab.security.authentication.api-url");
        if (endpoint != null && !endpoint.isBlank()) {
            return new RemoteApiBaobabAuthenticationProvider(endpoint, mapper,
                    environment.getProperty("baobab.security.authentication.allow-loopback-http", Boolean.class, false));
        }
        // Lazy resolution permits application authentication beans without coupling startup to a user store.
        BaobabAuthenticationProvider fallback = new SpringBaobabAuthenticationProvider(authentication -> {
            AuthenticationManager manager = managers.getIfAvailable();
            if (manager != null) return manager.authenticate(authentication);
            UserDetailsService service = users.getIfAvailable();
            if (service == null) {
                // Explicit local/test convenience only. Custom providers and Spring stores always take precedence.
                boolean demo = environment.acceptsProfiles(org.springframework.core.env.Profiles.of("local", "test", "load-test", "baobab-test"))
                        && environment.getProperty("baobab.security.seed-demo-users", Boolean.class, false);
                var local = localCredentials.getIfAvailable();
                if (local != null) {
                    String tenant = String.valueOf(((java.util.Map<?, ?>) authentication.getDetails()).get("tenantId"));
                    var identity = local.authenticate(tenant, authentication.getName(), String.valueOf(authentication.getCredentials()));
                    return org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(identity, null, java.util.List.of());
                }
                var security = securityServices.getIfAvailable();
                if (!demo || security == null || !com.baobab.core.security.BaobabSecurityService.DEVELOPER_EMAIL.equals(authentication.getName()))
                    throw new BadCredentialsException("No authentication provider configured");
                String tenant = String.valueOf(((java.util.Map<?, ?>) authentication.getDetails()).get("tenantId"));
                var snapshot = security.resolveMachineClientSnapshot(tenant, "developer-client", String.valueOf(authentication.getCredentials()))
                        .orElseThrow(() -> new BadCredentialsException("Invalid local example credentials"));
                var current = snapshot.currentUser();
                var identity = new com.baobab.core.security.BaobabAuthenticatedUser(current.actor(), current.email(), current.email(),
                        current.displayName(), tenant, java.util.Set.copyOf(snapshot.roles()), java.util.Map.of("source", "local-example"));
                return org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(identity, null, java.util.List.of());
            }
            DaoAuthenticationProvider provider = new DaoAuthenticationProvider(service); provider.setPasswordEncoder(encoder);
            return new ProviderManager(provider).authenticate(authentication);
        }, environment.getProperty("baobab.security.authentication.spring-tenant", "default"));
        if (localCredentials.getIfAvailable() != null && managers.getIfAvailable() == null && users.getIfAvailable() == null && identityUsers.getIfAvailable() != null && transactions.getIfAvailable() != null)
            fallback = new LocalLifecycleAuthenticationProvider(fallback, localCredentials.getObject(), identityUsers.getObject(), transactions.getObject());
        return fallback;
    }
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="baobab.security.authentication.local.enabled", havingValue="true")
    public LocalBaobabCredentials localBaobabCredentials(org.springframework.jdbc.core.JdbcTemplate jdbc,
            PasswordEncoder encoder, com.baobab.core.security.BaobabSecurityService security, ObjectMapper mapper,
            Environment environment) {
        return new LocalBaobabCredentials(jdbc, encoder, security, mapper,
                environment.getProperty("baobab.security.password.min-length", Integer.class, 12));
    }
    @Bean
    @org.springframework.core.annotation.Order(230)
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="baobab.security.authentication.local.enabled", havingValue="true")
    public org.springframework.boot.ApplicationRunner localCredentialBootstrap(LocalBaobabCredentials credentials, Environment environment,
            com.baobab.server.config.BaobabWorkspaceLocator workspace, com.baobab.server.config.BaobabSecurityBootstrapper security) {
        return args -> {
            boolean demo = environment.getProperty("baobab.security.seed-demo-users", Boolean.class, false);
            // A password of its own, so new API credentials never change how the demo developer signs in.
            if (demo) security.seededTenants().forEach(credentials::provisionDemoDeveloper);
            String file = environment.getProperty("baobab.security.authentication.local.bootstrap-file");
            credentials.bootstrap("default", file == null || file.isBlank() ? null : java.nio.file.Path.of(file));
            // Accounts the installer did not give a password get a random one, changed at first sign-in.
            if (environment.getProperty("baobab.security.authentication.local.initial-passwords", Boolean.class, true)) {
                String configured = environment.getProperty("baobab.security.authentication.local.initial-passwords-file");
                var accounts = demo ? java.util.List.of(com.baobab.core.security.BaobabSecurityService.ADMIN_EMAIL)
                        : java.util.List.of(com.baobab.core.security.BaobabSecurityService.ADMIN_EMAIL, com.baobab.core.security.BaobabSecurityService.DEVELOPER_EMAIL);
                credentials.provisionInitialPasswords("default", configured != null && !configured.isBlank() ? java.nio.file.Path.of(configured)
                        : workspace.workspaceRoot().resolve(".baobab").resolve("initial-passwords.txt"), accounts);
            }
        };
    }
    @Bean @ConditionalOnMissingBean(LoginRateLimiter.class)
    public LoginRateLimiter loginRateLimiter(Clock clock, Environment environment,
            ObjectProvider<org.springframework.jdbc.core.JdbcTemplate> templates) {
        String storage = environment.getProperty("baobab.security.login-rate-limit.storage", "jdbc");
        return new LoginRateLimiter(clock,
                environment.getProperty("baobab.security.login-rate-limit.account-attempts", Integer.class, 10),
                environment.getProperty("baobab.security.login-rate-limit.address-attempts", Integer.class, 60),
                environment.getProperty("baobab.security.login-rate-limit.window-seconds", Long.class, 60L),
                jdbcStorage(storage) && templates.getIfAvailable() != null ? new SharedAuthenticationDatabase(templates.getObject()) : null);
    }
    private boolean jdbcStorage(String storage) {
        if (!java.util.Set.of("memory", "jdbc").contains(storage)) throw new IllegalArgumentException("Authentication storage must be memory or jdbc");
        return storage.equals("jdbc");
    }
}
