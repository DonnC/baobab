package com.baobab.server.auth;

import com.baobab.core.security.*;
import com.baobab.core.exception.BaobabValidationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

/** Adds local enrollment/password lifecycle to the existing local/Spring authentication path. */
public final class LocalLifecycleAuthenticationProvider implements BaobabAuthenticationProvider {
    private final BaobabAuthenticationProvider login;
    private final LocalBaobabCredentials credentials;
    private final BaobabIdentityUsers users;
    private final TransactionTemplate transactions;
    public LocalLifecycleAuthenticationProvider(BaobabAuthenticationProvider login, LocalBaobabCredentials credentials,
            BaobabIdentityUsers users, PlatformTransactionManager manager) {
        this.login=login; this.credentials=credentials; this.users=users; this.transactions=new TransactionTemplate(manager);
    }
    @Override public String source() { return BaobabSecurityService.LOCAL_IDENTITY_SOURCE; }
    @Override public Set<Capability> capabilities() { return Set.of(Capability.LOGIN,Capability.REGISTER,Capability.CHANGE_PASSWORD,Capability.SET_PASSWORD,Capability.FIND_USER,Capability.SEARCH_USERS); }
    @Override public BaobabAuthenticatedUser authenticate(BaobabAuthenticationRequest request) { return login.authenticate(request); }
    @Override public BaobabUserProfile register(BaobabRegistrationRequest request) {
        if(request.email()==null || request.email().isBlank()) throw new BaobabValidationException("Email is required");
        return TenantContext.callAs(TenantContext.system(request.tenantId()),()->transactions.execute(status->{
            var profile=new BaobabUserProfile(UUID.randomUUID().toString(),request.email(),request.firstName(),
                    request.lastName(),request.phone(),true,request.additionalData());
            var user=users.upsert(source(),profile);
            credentials.setPassword(request.tenantId(),user.getEmail(),request.password());
            return profile;
        }));
    }
    @Override public Optional<BaobabUserProfile> findUser(String tenant,String key) {
        return TenantContext.callAs(TenantContext.system(tenant),()->users.localProfile(key));
    }
    @Override public BaobabUserPage searchUsers(BaobabUserQuery query) {
        return TenantContext.callAs(TenantContext.system(query.tenantId()),()->users.localUsers(query));
    }
    @Override public void changePassword(String tenant,String username,String current,String next) { credentials.changePassword(tenant,username,current,next); }
    @Override public void setPassword(String tenant,String username,String password) { credentials.setPassword(tenant,username,password); }
}
