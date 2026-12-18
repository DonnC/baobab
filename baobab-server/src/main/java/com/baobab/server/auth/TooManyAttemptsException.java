package com.baobab.server.auth;

import org.springframework.security.core.AuthenticationException;

public class TooManyAttemptsException extends AuthenticationException {

    private final long retryAfterSeconds;

    public TooManyAttemptsException(long retryAfterSeconds) {
        super("Too many sign-in attempts. Try again later.");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
