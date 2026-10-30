package com.baobab.core.security;

import java.util.Optional;

/**
 * Accepts bearer tokens that Baobab did not issue, such as an identity server's access token,
 * an SSO assertion or a partner's signed token. Register as a Spring bean in an app.
 *
 * <p>A bearer token that is not a Baobab session is offered to each authenticator in bean order;
 * the first identity returned is used. Return empty for a token you do not recognise so the next
 * authenticator can try; throw only when the token is yours but invalid. The identity's roles
 * decide its permissions, as with {@link BaobabAuthenticationProvider}. Cache verification
 * results yourself if checking a token is expensive.</p>
 */
@FunctionalInterface
public interface BaobabTokenAuthenticator {

    /** The identity for {@code token} in {@code tenantId}, or empty when this authenticator does not recognise it. */
    Optional<BaobabAuthenticatedUser> authenticate(String token, String tenantId);
}
