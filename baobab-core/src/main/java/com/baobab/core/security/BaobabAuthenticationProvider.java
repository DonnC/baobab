package com.baobab.core.security;

/** Implement as an app Spring bean to authenticate against any trusted API or identity store. */
@FunctionalInterface
public interface BaobabAuthenticationProvider {
    BaobabAuthenticatedUser authenticate(BaobabAuthenticationRequest request);
}
