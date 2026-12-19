package com.baobab.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerAutoConfiguration;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerJwtAutoConfiguration;

@SpringBootApplication(scanBasePackages = "com.baobab", exclude = {
        UserDetailsServiceAutoConfiguration.class,
        // com.baobab.server.sso sets the authorization server up, with keys that are kept and shared between servers.
        OAuth2AuthorizationServerAutoConfiguration.class, OAuth2AuthorizationServerJwtAutoConfiguration.class})
public class BaobabServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(BaobabServerApplication.class, args);
    }
}

