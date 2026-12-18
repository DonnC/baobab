package com.baobab.core.security;

import com.baobab.core.document.ConnectedApp;

import java.util.Map;
import java.util.Set;

/**
 * Adds to what an application learns about the person who signs in to it. Register a bean in an app.
 *
 * <p>The claims go into the ID token and the answer of {@code /userinfo}. {@code scopes} are the ones the person
 * allowed; check them before adding anything personal.</p>
 */
@FunctionalInterface
public interface BaobabSignInClaims {

    void add(BaobabAuthenticatedUser user, ConnectedApp app, Set<String> scopes, Map<String, Object> claims);
}
