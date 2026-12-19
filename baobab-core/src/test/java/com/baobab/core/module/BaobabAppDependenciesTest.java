package com.baobab.core.module;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaobabAppDependenciesTest {

    @Test
    void shouldAcceptFrameworkAndEnabledAppDependencies() {
        BaobabAppManifest customer = app("customer", List.of("baobab-core"));
        BaobabAppManifest loans = app("loans", List.of("baobab-core", "customer >=0.2.0,<1.0.0"));

        assertThat(BaobabAppDependencies.unmet(List.of(customer, loans))).isEmpty();
    }

    @Test
    void shouldResolveDependenciesByArtifactId() {
        BaobabAppManifest customer = app("customer", List.of());
        BaobabAppManifest loans = app("loans", List.of("baobab-customer"));

        assertThat(BaobabAppDependencies.unmet(List.of(customer, loans))).isEmpty();
    }

    @Test
    void shouldRefuseStartupWhenProviderIsMissingOrDisabled() {
        BaobabAppManifest loans = app("loans", List.of("customer >=0.2.0"));

        assertThatThrownBy(() -> BaobabAppDependencies.requireSatisfied(List.of(loans)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("loans requires customer >=0.2.0 (not installed or disabled)");
    }

    @Test
    void shouldRefuseAnInstalledVersionOutsideTheRange() {
        BaobabAppManifest customer = app("customer", List.of());
        BaobabAppManifest loans = app("loans", List.of("customer >=0.3.0,<1.0.0"));

        assertThat(BaobabAppDependencies.unmet(List.of(customer, loans)))
                .containsExactly("loans requires customer >=0.3.0,<1.0.0 (installed 0.2.0)");
        assertThat(BaobabAppDependencies.unmet(List.of(customer, app("audit", List.of("customer ==0.2", "customer !=0.2.1"))))).isEmpty();
    }

    @Test
    void shouldCompareVersionsByTheirNumbers() {
        assertThat(BaobabAppDependencies.compareVersions("0.10.0", "0.9.9")).isPositive();
        assertThat(BaobabAppDependencies.compareVersions("1.0", "1.0.0")).isZero();
        assertThat(BaobabAppDependencies.compareVersions("1.0.0-SNAPSHOT", "1.0.0")).isNegative();
        assertThat(BaobabAppDependencies.parse("customer >= 0.2.0, <1").constraints()).hasSize(2);
    }

    @Test
    void shouldRejectMalformedDependency() {
        BaobabAppManifest broken = app("broken", List.of(">=1.0"));

        assertThatThrownBy(() -> BaobabAppDependencies.unmet(List.of(broken)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static BaobabAppManifest app(String appId, List<String> dependencies) {
        return new BaobabAppManifest(appId, "baobab-" + appId, appId, "com.example." + appId, "baobab-" + appId,
                "0.2.0", "1", dependencies, true, true, "Example", "Example app");
    }
}
