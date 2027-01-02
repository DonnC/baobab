package com.example.botsdemo.registry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Where the sample registry is and how to sign in to it. The registry is a public web page this app ships
 * ({@code /bots-demo/registry}); its demo account is printed on the page, so it is no secret. A real bot would read
 * its sign-in from a secret field, never from code.
 */
@Component
public class RegistrySite {
    private final String url;
    private final String user;
    private final String password;

    public RegistrySite(@Value("${bots-demo.registry-url:http://localhost:4200/bots-demo/registry}") String url,
                        @Value("${bots-demo.registry-user:demo}") String user,
                        @Value("${bots-demo.registry-password:registry-demo}") String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    public String url() { return url; }
    public String user() { return user; }
    public String password() { return password; }
}
