package com.baobab.server.sso;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Signing in to other applications with a Baobab account.
 *
 * @param enabled              off when false; until an administrator adds a Connected App nobody can be sent here
 * @param issuer               this server's public address, such as {@code https://baobab.example.com}; taken from each request when empty
 * @param accessTokenLifetime  how long an application may use one access token; Baobab itself checks with each use that it still holds
 * @param refreshTokenLifetime how long a server application may go without asking for a new one
 */
@ConfigurationProperties("baobab.security.sso")
public record SsoProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("") String issuer,
        @DefaultValue("1h") Duration accessTokenLifetime,
        @DefaultValue("12h") Duration refreshTokenLifetime) {
}
