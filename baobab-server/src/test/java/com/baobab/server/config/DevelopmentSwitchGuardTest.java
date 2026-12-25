package com.baobab.server.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DevelopmentSwitchGuardTest {

    @Test
    void developmentSwitchesNeedALoopbackOnlyServer() {
        assertThatThrownBy(() -> BaobabSecurityConfiguration.requireLoopbackForDevelopmentSwitches(new MockEnvironment(), true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("every address");
        assertThatThrownBy(() -> BaobabSecurityConfiguration.requireLoopbackForDevelopmentSwitches(
                new MockEnvironment().withProperty("server.address", "0.0.0.0"), true)).hasMessageContaining("0.0.0.0");
        assertThatThrownBy(() -> BaobabSecurityConfiguration.requireLoopbackForDevelopmentSwitches(
                new MockEnvironment().withProperty("spring.h2.console.enabled", "true"), false)).hasMessageContaining("h2.console");

        assertThatCode(() -> BaobabSecurityConfiguration.requireLoopbackForDevelopmentSwitches(
                new MockEnvironment().withProperty("server.address", "127.0.0.1"), true)).doesNotThrowAnyException();
        assertThatCode(() -> BaobabSecurityConfiguration.requireLoopbackForDevelopmentSwitches(new MockEnvironment(), false))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> BaobabSecurityConfiguration.requireLoopbackForDevelopmentSwitches(
                new MockEnvironment().withProperty("server.forward-headers-strategy", "framework"), false)).hasMessageContaining("native");
    }
}
