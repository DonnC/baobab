package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticationProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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
import java.time.Duration;
import com.fasterxml.jackson.databind.ObjectMapper;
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
        Environment environment = savedSettings == null ? deploymentEnvironment : savedSettings.environment();
        if (environment.getProperty("baobab.security.authentication.ad.enabled", Boolean.class, false))
            return new BaobabAuthenticationGateway(customProviders, new NativeAdAuthenticationProvider(environment, identityUsers.getObject(), securityServices.getObject()));
        String endpoint = environment.getProperty("baobab.security.authentication.api-url");
        if (endpoint != null && !endpoint.isBlank()) {
            return new BaobabAuthenticationGateway(customProviders, new RemoteApiBaobabAuthenticationProvider(endpoint, mapper,
                    environment.getProperty("baobab.security.authentication.allow-loopback-http", Boolean.class, false)));
        }
        // Lazy resolution permits application authentication beans without coupling startup to a user store.
        BaobabAuthenticationProvider fallback = new SpringBaobabAuthenticationProvider(authentication -> {
            AuthenticationManager manager = managers.getIfAvailable();
            if (manager != null) return manager.authenticate(authentication);
            UserDetailsService service = users.getIfAvailable();
            if (service == null) {
                // Explicit local/test convenience only. Custom providers and Spring stores always take precedence.
                boolean demo = environment.acceptsProfiles(org.springframework.core.env.Profiles.of("local", "test", "load-test"))
                        && environment.getProperty("baobab.security.seed-demo-users", Boolean.class, false);
                var local = localCredentials.getIfAvailable();
                if (local != null) {
                    String tenant = String.valueOf(((java.util.Map<?, ?>) authentication.getDetails()).get("tenantId"));
                    try {
                        var identity = local.authenticate(tenant, authentication.getName(), String.valueOf(authentication.getCredentials()));
                        return org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(identity, null, java.util.List.of());
                    } catch (org.springframework.security.core.AuthenticationException failure) {
                        // A clone's demo developer has no local password; every other account must match one.
                        if (!demo || !com.baobab.core.security.BaobabSecurityService.DEVELOPER_EMAIL.equals(authentication.getName())) {
                            throw failure;
                        }
                    }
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
            DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
            provider.setUserDetailsService(service); provider.setPasswordEncoder(encoder);
            return new ProviderManager(provider).authenticate(authentication);
        }, environment.getProperty("baobab.security.authentication.spring-tenant", "default"));
        if (localCredentials.getIfAvailable() != null && managers.getIfAvailable() == null && users.getIfAvailable() == null && identityUsers.getIfAvailable() != null && transactions.getIfAvailable() != null)
            fallback = new LocalLifecycleAuthenticationProvider(fallback, localCredentials.getObject(), identityUsers.getObject(), transactions.getObject());
        return new BaobabAuthenticationGateway(customProviders, fallback);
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
            com.baobab.server.config.BaobabWorkspaceLocator workspace) {
        return args -> {
            String file = environment.getProperty("baobab.security.authentication.local.bootstrap-file");
            credentials.bootstrap("default", file == null || file.isBlank() ? null : java.nio.file.Path.of(file));
            // Accounts the installer did not give a password get a random one, changed at first sign-in.
            if (environment.getProperty("baobab.security.authentication.local.initial-passwords", Boolean.class, true)) {
                String configured = environment.getProperty("baobab.security.authentication.local.initial-passwords-file");
                // A local demo developer already signs in with its documented example secret.
                boolean demo = environment.getProperty("baobab.security.seed-demo-users", Boolean.class, false);
                var accounts = demo ? java.util.List.of(com.baobab.core.security.BaobabSecurityService.ADMIN_EMAIL)
                        : java.util.List.of(com.baobab.core.security.BaobabSecurityService.ADMIN_EMAIL, com.baobab.core.security.BaobabSecurityService.DEVELOPER_EMAIL);
                credentials.provisionInitialPasswords("default", configured != null && !configured.isBlank() ? java.nio.file.Path.of(configured)
                        : workspace.workspaceRoot().resolve(".baobab").resolve("initial-passwords.txt"), accounts);
            }
        };
    }
    @Bean @ConditionalOnMissingBean(BaobabSessionStore.class)
    public BaobabSessionStore baobabSessionStore(Clock clock,
            @Value("${baobab.security.sessions.ttl-seconds:900}") long ttl,
            @Value("${baobab.security.sessions.max-lifetime-seconds:43200}") long maxLifetime,
            @Value("${baobab.security.sessions.capacity:10000}") int capacity,
            Environment environment, ObjectProvider<org.springframework.jdbc.core.JdbcTemplate> templates, ObjectMapper mapper) {
        if (jdbcStorage(environment.getProperty("baobab.security.sessions.storage", "memory"))) {
            return new JdbcBaobabSessionStore(templates.getObject(), mapper, clock, Duration.ofSeconds(ttl),
                    Duration.ofSeconds(maxLifetime), capacity);
        }
        return new BaobabSessionStore(clock, Duration.ofSeconds(ttl), Duration.ofSeconds(maxLifetime), capacity);
    }
    @Bean @ConditionalOnMissingBean(LoginRateLimiter.class)
    public LoginRateLimiter loginRateLimiter(Clock clock, Environment environment,
            ObjectProvider<org.springframework.jdbc.core.JdbcTemplate> templates) {
        String storage = environment.getProperty("baobab.security.login-rate-limit.storage",
                environment.getProperty("baobab.security.sessions.storage", "memory"));
        return new LoginRateLimiter(clock,
                environment.getProperty("baobab.security.login-rate-limit.account-attempts", Integer.class, 10),
                environment.getProperty("baobab.security.login-rate-limit.address-attempts", Integer.class, 60),
                environment.getProperty("baobab.security.login-rate-limit.window-seconds", Long.class, 60L),
                jdbcStorage(storage) ? new SharedAuthenticationDatabase(templates.getObject()) : null);
    }
    private boolean jdbcStorage(String storage) {
        if (!java.util.Set.of("memory", "jdbc").contains(storage)) throw new IllegalArgumentException("Authentication storage must be memory or jdbc");
        return storage.equals("jdbc");
    }
}
