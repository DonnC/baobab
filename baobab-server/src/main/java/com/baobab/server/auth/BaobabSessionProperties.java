package com.baobab.server.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * What Spring's {@code spring.session.*} settings do not cover.
 *
 * @param maxLifetime how long after signing in a session ends, however busy it is
 */
@ConfigurationProperties(prefix = "baobab.security.sessions")
public record BaobabSessionProperties(@DefaultValue("12h") Duration maxLifetime) {
}
