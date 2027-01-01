package com.baobab.server.auth;

import com.baobab.core.security.*;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;

class LateAuthenticationProviderTest {
    @Test void localLoginIsAvailableWithoutReplacingCustomProviders() {
        var local = org.mockito.Mockito.mock(LocalBaobabCredentials.class);
        var identity = new BaobabAuthenticatedUser("local", "alice", null, null, "default", Set.of(), Map.of("source", "local"));
        org.mockito.Mockito.when(local.authenticate("default", "alice", "password")).thenReturn(identity);
        var runner = new ApplicationContextRunner().withUserConfiguration(BaobabAuthenticationConfiguration.class)
                .withBean(ObjectMapper.class, ObjectMapper::new).withBean(Clock.class, Clock::systemUTC).withBean(com.baobab.core.limit.BaobabLimits.class, () -> new com.baobab.core.limit.BaobabLimits(new com.baobab.core.shared.MemorySharedStore(1000)))
                .withBean(org.springframework.security.crypto.password.PasswordEncoder.class, BCryptPasswordEncoder::new)
                .withBean(LocalBaobabCredentials.class, () -> local);
        runner.run(context -> assertThat(context.getBean(BaobabAuthenticationGateway.class)
                .authenticate(new BaobabAuthenticationRequest("default", "alice", "password"))).isEqualTo(identity));
        runner.withUserConfiguration(AppConfiguration.class).run(context -> assertThat(context.getBean(BaobabAuthenticationGateway.class)
                .authenticate(new BaobabAuthenticationRequest("default", "alice", "password")).metadata()).containsEntry("source", "installed-app"));
    }
    @Test void localExampleLoginUsesSeededMachineIdentityWithoutEnablingProductionPasswords() {
        var security = org.mockito.Mockito.mock(BaobabSecurityService.class);
        var snapshot = new BaobabSecuritySnapshot("tenant-alpha", false,
                new BaobabCurrentUser("developer@baobab.local", "developer@baobab.local", "Example", true, "Active", java.util.List.of("Developer"), null),
                Map.of(), Map.of());
        org.mockito.Mockito.when(security.resolveMachineClientSnapshot("tenant-alpha", "developer-client", "developer-secret"))
                .thenReturn(java.util.Optional.of(snapshot));
        var runner = new ApplicationContextRunner().withUserConfiguration(BaobabAuthenticationConfiguration.class)
                .withBean(ObjectMapper.class, ObjectMapper::new).withBean(Clock.class, Clock::systemUTC).withBean(com.baobab.core.limit.BaobabLimits.class, () -> new com.baobab.core.limit.BaobabLimits(new com.baobab.core.shared.MemorySharedStore(1000)))
                .withBean(org.springframework.security.crypto.password.PasswordEncoder.class, BCryptPasswordEncoder::new)
                .withBean(BaobabSecurityService.class, () -> security);
        runner.withPropertyValues("spring.profiles.active=local", "baobab.security.seed-demo-users=true").run(context -> {
            assertThat(context.getBean(BaobabAuthenticationGateway.class).authenticate(
                    new BaobabAuthenticationRequest("tenant-alpha", "developer@baobab.local", "developer-secret")).roles())
                    .containsExactly("Developer");
        });
        runner.run(context -> org.assertj.core.api.Assertions.assertThatThrownBy(() -> context.getBean(BaobabAuthenticationGateway.class)
                .authenticate(new BaobabAuthenticationRequest("tenant-alpha", "developer@baobab.local", "developer-secret")))
                .isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class));
    }
    @Configuration static class AppConfiguration {
        @Bean static BeanDefinitionRegistryPostProcessor lateProviderRegistration() {
            return registry -> registry.registerBeanDefinition("installedAppProvider", new RootBeanDefinition(
                    BaobabAuthenticationProvider.class, () -> (BaobabAuthenticationProvider) request -> new BaobabAuthenticatedUser(
                    "late-user", request.username(), null, null, request.tenantId(), Set.of(), Map.of("source", "installed-app"))));
        }
    }
    @Test void installedAppProviderWinsEvenWhenDiscoveredAfterFrameworkConfiguration() {
        new ApplicationContextRunner().withUserConfiguration(BaobabAuthenticationConfiguration.class, AppConfiguration.class)
                .withBean(ObjectMapper.class, ObjectMapper::new).withBean(Clock.class, Clock::systemUTC).withBean(com.baobab.core.limit.BaobabLimits.class, () -> new com.baobab.core.limit.BaobabLimits(new com.baobab.core.shared.MemorySharedStore(1000)))
                .withBean(org.springframework.security.crypto.password.PasswordEncoder.class, BCryptPasswordEncoder::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var user = context.getBean(BaobabAuthenticationGateway.class).authenticate(
                            new BaobabAuthenticationRequest("default", "alice", "password"));
                    assertThat(user.metadata()).containsEntry("source", "installed-app");
                });
    }
    @Test void defaultAdapterUsesConfiguredSpringUserStore() {
        var encoder = new BCryptPasswordEncoder();
        new ApplicationContextRunner().withUserConfiguration(BaobabAuthenticationConfiguration.class)
                .withBean(ObjectMapper.class, ObjectMapper::new).withBean(Clock.class, Clock::systemUTC).withBean(com.baobab.core.limit.BaobabLimits.class, () -> new com.baobab.core.limit.BaobabLimits(new com.baobab.core.shared.MemorySharedStore(1000)))
                .withBean(org.springframework.security.crypto.password.PasswordEncoder.class, () -> encoder)
                .withBean(org.springframework.security.core.userdetails.UserDetailsService.class, () ->
                        new org.springframework.security.provisioning.InMemoryUserDetailsManager(
                                org.springframework.security.core.userdetails.User.withUsername("alice")
                                        .password(encoder.encode(" password ")).roles("Developer").build()))
                .run(context -> {
                    var user = context.getBean(BaobabAuthenticationGateway.class).authenticate(
                            new BaobabAuthenticationRequest("default", "alice", " password "));
                    assertThat(user.roles()).containsExactly("Developer");
                    assertThat(user.tenantId()).isEqualTo("default");
                });
    }
}
