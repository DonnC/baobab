package com.baobab.core.security;

import java.util.Map;

/**
 * Thrown by a {@link BaobabAuthenticationProvider} when the password was right but sign-in needs
 * another step, such as a one-time code. The login endpoint answers 401 with {@code challenge}
 * and {@code details}; the client asks the user and signs in again with the answer in
 * {@code factors} (for example {@code {"otp": "123456"}}), which the provider reads from
 * {@link BaobabAuthenticationRequest#factors()}.
 */
public class BaobabSignInChallenge extends RuntimeException {

    private final String challenge;
    private final Map<String, Object> details;

    /** {@code details} reach the client, so never put secrets in them. */
    public BaobabSignInChallenge(String challenge, Map<String, Object> details) {
        super("Sign-in needs another step: " + challenge, null, false, false);
        this.challenge = challenge;
        this.details = details == null ? Map.of() : Map.copyOf(details);
    }

    public String challenge() {
        return challenge;
    }

    public Map<String, Object> details() {
        return details;
    }
}
