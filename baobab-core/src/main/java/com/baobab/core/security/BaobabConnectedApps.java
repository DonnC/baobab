package com.baobab.core.security;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Applications people sign in to with their Baobab account, in the current workspace. Create and change one like any
 * document, {@code Baobab.create("ConnectedApp", values)}; this adds what saving does not do.
 */
public interface BaobabConnectedApps {

    /** Whether this deployment signs people in to other applications; {@code baobab.security.sso.enabled=false} turns it off. */
    boolean enabled();

    /**
     * Gives a Server app a new secret and returns it. Only its hash is kept, so this is the one time it can be read;
     * the old secret stops working.
     */
    String newSecret(String name);

    /** What the application needs to send people here: the values to enter, and examples with them filled in. */
    AppSetup setup(String name);

    /**
     * @param issuer          this server's address, as applications know it
     * @param discovery       where a library reads everything else about the server
     * @param scopes          what to ask for, separated by spaces
     * @param returnAddresses where people are sent after signing in
     * @param problems        what still keeps people from signing in, in words for an administrator; empty when nothing does
     */
    record AppSetup(String issuer, String discovery, @JsonProperty("client_id") String clientId, String scopes,
                    @JsonProperty("return_addresses") List<String> returnAddresses,
                    List<String> problems, List<Example> examples) {}

    /** One way to connect, ready to paste. {@code language} names the syntax, such as {@code yaml}. */
    record Example(String label, String language, String code) {}

    /** Signs a user out of the app and forgets what they allowed it, so it asks again. */
    void withdraw(String name, String username);

    /**
     * Ends every sign-in and token of the app, for everyone, without changing its secret or what people allowed. People
     * sign in again; an app with a Sign-out Notice Address is told about each person.
     *
     * @return how many people were signed out
     */
    int endSignIns(String name);
}
