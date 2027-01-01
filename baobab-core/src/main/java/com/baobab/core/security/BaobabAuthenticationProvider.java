package com.baobab.core.security;

import com.baobab.core.exception.BaobabAuthenticationException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/** Implement as an app Spring bean to authenticate against any trusted API or identity store. */
@FunctionalInterface
public interface BaobabAuthenticationProvider {
    enum Capability { LOGIN, PASSWORDLESS_LOGIN, REGISTER, FIND_USER, SEARCH_USERS, REFETCH, SYNC, VERIFICATION, CHANGE_PASSWORD, SET_PASSWORD }

    BaobabAuthenticatedUser authenticate(BaobabAuthenticationRequest request);

    /** Stable installation-configured source key, never a Java class name or mutable display label. */
    default String source() { return "custom"; }
    default Set<Capability> capabilities() { return Set.of(Capability.LOGIN); }
    default BaobabUserProfile register(BaobabRegistrationRequest request) { throw unsupported(Capability.REGISTER); }
    default Optional<BaobabUserProfile> findUser(String tenantId, String externalId) { throw unsupported(Capability.FIND_USER); }
    default BaobabUserPage searchUsers(BaobabUserQuery query) { throw unsupported(Capability.SEARCH_USERS); }
    default BaobabUserProfile refetch(String tenantId, String externalId) { throw unsupported(Capability.REFETCH); }
    /** Invoke the batch consumer incrementally; do not accumulate the full directory in memory. */
    default void sync(BaobabUserQuery query, Consumer<List<BaobabUserProfile>> batch) { throw unsupported(Capability.SYNC); }
    default BaobabVerificationResult beginVerification(BaobabVerificationRequest request) { throw unsupported(Capability.VERIFICATION); }
    default BaobabVerificationResult verify(BaobabVerificationRequest request) { throw unsupported(Capability.VERIFICATION); }
    default void changePassword(String tenantId, String username, String currentPassword, String newPassword) { throw unsupported(Capability.CHANGE_PASSWORD); }
    default void setPassword(String tenantId, String username, String newPassword) { throw unsupported(Capability.SET_PASSWORD); }

    private static BaobabAuthenticationException unsupported(Capability capability) {
        return new BaobabAuthenticationException(
                BaobabAuthenticationException.Reason.UNSUPPORTED_OPERATION,
                "The identity provider does not support " + capability.name().toLowerCase(Locale.ROOT));
    }
}
