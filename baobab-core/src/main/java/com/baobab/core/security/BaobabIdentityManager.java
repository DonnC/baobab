package com.baobab.core.security;

import com.baobab.core.document.User;
import com.baobab.core.job.JobOptions;
import java.util.Optional;

/** App-facing lifecycle facade. Provider calls are trusted Java; HTTP boundaries enforce their own policy. */
public interface BaobabIdentityManager {
    BaobabAuthenticationProvider provider();
    default Optional<BaobabUserProfile> findUser(String key) { return provider().findUser(TenantContext.requireTenantId(),key); }
    default BaobabUserPage searchUsers(String search) { return provider().searchUsers(new BaobabUserQuery(TenantContext.requireTenantId(),search)); }
    User register(BaobabRegistrationRequest request);
    String sync();
    String sync(JobOptions options);
    String refetch(String email);
    String refetch(String email, JobOptions options);
}
