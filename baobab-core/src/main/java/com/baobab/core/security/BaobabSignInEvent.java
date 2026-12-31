package com.baobab.core.security;

import java.time.Instant;

/**
 * Published after each sign-in outcome, for apps that watch sign-ins, such as a security monitor raising an alert on
 * many failures from one address. Listen with Spring's {@code @EventListener}:
 *
 * <pre>{@code
 * @Component
 * class FailedSignIns {
 *     @EventListener
 *     void on(BaobabSignInEvent event) {
 *         if (event.outcome() == BaobabSignInEvent.Outcome.FAILED) count(event.tenantId(), event.address());
 *     }
 * }
 * }</pre>
 *
 * Delivered on a Baobab thread after the outcome, never in the sign-in request, so a listener cannot slow sign-in or
 * change its result. Delivery is bounded: when listeners fall far behind, the newest events are dropped and counted
 * in the {@code baobab.signin.events.dropped} metric. The tenant context is set to the event's workspace while
 * listeners run. Passwords, one-time codes, session ids and tokens are never in an event.
 *
 * @param outcome   what happened
 * @param tenantId  the workspace signed in to
 * @param username  who signed in, or the identifier tried when it failed (it may not be a real user)
 * @param address   the client address the server saw
 * @param userAgent the client's user agent, at most 300 characters, empty when unknown
 * @param method    how: {@link #PASSWORD} (Desk, the API and the sign-in page, through the configured provider) or
 *                  {@link #API_SECRET} (a program's client id and secret)
 * @param reason    for FAILED and LOCKED, a short reason such as "invalid credentials"; empty otherwise
 * @param at        when
 */
public record BaobabSignInEvent(Outcome outcome, String tenantId, String username, String address, String userAgent,
                                String method, String reason, Instant at) {

    public static final String PASSWORD = "password";
    public static final String API_SECRET = "api-secret";

    public enum Outcome {
        /** Signed in. */
        SUCCEEDED,
        /** Refused: wrong credentials, a blocked account, or the sign-in service unavailable. */
        FAILED,
        /** Refused before checking, because of too many recent attempts. */
        LOCKED,
        /** Signed out of one session. */
        SIGNED_OUT,
        /** Every session of the user ended on purpose, as after a password change or reset. */
        SESSIONS_ENDED
    }
}
