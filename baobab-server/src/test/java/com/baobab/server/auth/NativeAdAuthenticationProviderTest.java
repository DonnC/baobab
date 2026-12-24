package com.baobab.server.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import javax.naming.directory.BasicAttributes;
import java.util.Base64;
import static org.assertj.core.api.Assertions.*;

class NativeAdAuthenticationProviderTest {
    private NativeAdAuthenticationProvider provider() {
        return new NativeAdAuthenticationProvider(new MockEnvironment()
                .withProperty("baobab.security.authentication.ad.url","ldaps://directory.example.org")
                .withProperty("baobab.security.authentication.ad.bind-user","CN=Reader,DC=example,DC=org")
                .withProperty("baobab.security.authentication.ad.bind-password","test-only"),null,null);
    }
    @Test void untrustedTransportIsRefusedBeforeAnyConnection() {
        assertThatThrownBy(()->new NativeAdAuthenticationProvider(new MockEnvironment(),null,null))
                .isInstanceOf(com.baobab.core.exception.BaobabConfigurationException.class);
    }
    @Test void refusedBindsSayWhyInPlainWords() {
        java.util.function.Function<String,com.baobab.core.exception.BaobabAuthenticationException> refused=data->NativeAdAuthenticationProvider.refusedBy(
                new RuntimeException("[LDAP: error code 49 - 80090308: LdapErr: DSID-0C09044E, comment: AcceptSecurityContext error, data "+data+", v4563]"));
        assertThat(refused.apply("775").getMessage()).contains("locked");
        assertThat(refused.apply("775").getReason()).isEqualTo(com.baobab.core.exception.BaobabAuthenticationException.Reason.ACCOUNT_BLOCKED);
        assertThat(refused.apply("775").getStatusCode()).isEqualTo(403);
        assertThat(refused.apply("533").getMessage()).contains("disabled");
        assertThat(refused.apply("773").getMessage()).contains("password");
        assertThat(refused.apply("532").getMessage()).contains("expired");
        // A wrong password, or a code we do not know, gives nothing away.
        assertThat(refused.apply("52e").getReason()).isEqualTo(com.baobab.core.exception.BaobabAuthenticationException.Reason.INVALID_CREDENTIALS);
        assertThat(NativeAdAuthenticationProvider.refusedBy(new RuntimeException("boom")).getMessage()).isEqualTo("Invalid credentials or identity");
    }
    @Test void loginFiltersEscapeUserControlledLdapSyntax() {
        String filter=provider().loginFilter("a*)(mail=*)");
        assertThat(filter).doesNotContain("mail=a*").contains("\\2a\\29\\28mail=\\2a\\29");
    }
    @Test void profileUsesStableGuidAndCurrentAccountFlagsWithOptionalPhone() throws Exception {
        var attributes=new BasicAttributes(true);
        byte[] guid=new byte[16];guid[3]=7;
        attributes.put("objectGUID",guid);attributes.put("mail","user@example.org");attributes.put("givenName","User");
        attributes.put("userAccountControl","512");attributes.put("msDS-User-Account-Control-Computed","0");
        var provider=provider(); var profile=provider.profile(attributes);
        assertThat(profile.externalId()).isEqualTo(Base64.getUrlEncoder().withoutPadding().encodeToString(guid));
        assertThat(profile.enabled()).isTrue();assertThat(profile.phone()).isNull();
        // A lockout clears by itself in the directory, so it never disables the Baobab user; only "disabled" does.
        attributes.put("msDS-User-Account-Control-Computed","16");assertThat(provider.profile(attributes).enabled()).isTrue();
        attributes.put("userAccountControl","514");assertThat(provider.profile(attributes).enabled()).isFalse();
        assertThat(provider.capabilities()).doesNotContain(com.baobab.core.security.BaobabAuthenticationProvider.Capability.REGISTER);
    }
    @Test void domainScopeAndPagingAreCombinedWithoutSuppressingIncompleteResults() throws Exception {
        var provider=provider();
        var paging=new org.springframework.ldap.control.PagedResultsControlExchangeDirContextProcessor(25);
        var chain=(org.springframework.ldap.core.support.AggregateDirContextProcessor)provider.searchProcessor(paging);
        assertThat(chain.getDirContextProcessors()).hasSize(2).contains(paging);
        var scope=(org.springframework.ldap.control.AbstractRequestControlDirContextProcessor)chain.getDirContextProcessors().get(0);
        var control=scope.createRequestControl();
        assertThat(control.getID()).isEqualTo("1.2.840.113556.1.4.1339");
        assertThat(control.isCritical()).isTrue();assertThat(control.getEncodedValue()).isNull();
    }
    @Test void disablingDomainScopePreservesExplicitReferralFailureHandling() {
        var env=new MockEnvironment().withProperty("baobab.security.authentication.ad.url","ldaps://directory.example.org")
                .withProperty("baobab.security.authentication.ad.bind-user","reader")
                .withProperty("baobab.security.authentication.ad.bind-password","test-only")
                .withProperty("baobab.security.authentication.ad.domain-scope","false");
        var provider=new NativeAdAuthenticationProvider(env,null,null);
        var chain=(org.springframework.ldap.core.support.AggregateDirContextProcessor)provider.searchProcessor(null);
        assertThat(chain.getDirContextProcessors()).isEmpty();
    }
    @Test void accountsTheDirectoryHasNotLinkedKeepTheirBaobabPasswordButLinkedPeopleDoNot() {
        var context=org.mockito.Mockito.mock(org.springframework.ldap.core.support.LdapContextSource.class);
        var lookup=org.mockito.Mockito.mock(org.springframework.ldap.core.LdapTemplate.class);
        var users=org.mockito.Mockito.mock(BaobabIdentityUsers.class);
        var local=org.mockito.Mockito.mock(LocalBaobabCredentials.class);
        var env=new MockEnvironment().withProperty("baobab.security.authentication.ad.url","ldaps://directory.example.org")
                .withProperty("baobab.security.authentication.ad.bind-user","reader").withProperty("baobab.security.authentication.ad.bind-password","test-only");
        var provider=new NativeAdAuthenticationProvider(env,users,null,local,context,lookup);
        // The directory does not know the built-in administrator.
        org.mockito.Mockito.when(lookup.search(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(javax.naming.directory.SearchControls.class),org.mockito.ArgumentMatchers.<org.springframework.ldap.core.ContextMapper<NativeAdAuthenticationProvider.DirectoryIdentity>>any(),org.mockito.ArgumentMatchers.any(org.springframework.ldap.core.DirContextProcessor.class)))
                .thenReturn(java.util.List.of());
        var admin=new com.baobab.core.security.BaobabAuthenticatedUser("1","admin@example.org","admin@example.org","Admin","default",java.util.Set.of(),java.util.Map.of());
        org.mockito.Mockito.when(local.hasPassword(org.mockito.ArgumentMatchers.eq("default"),org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        org.mockito.Mockito.when(local.authenticate("default","admin@example.org","admin-secret")).thenReturn(admin);
        assertThat(provider.authenticate(new com.baobab.core.security.BaobabAuthenticationRequest("default","admin@example.org","admin-secret"))).isSameAs(admin);
        // Someone the directory linked cannot use a Baobab password instead.
        org.mockito.Mockito.when(users.isLinked("alice@example.org")).thenReturn(true);
        org.mockito.Mockito.when(local.authenticate("default","alice@example.org","old-secret")).thenReturn(admin);
        assertThatThrownBy(()->provider.authenticate(new com.baobab.core.security.BaobabAuthenticationRequest("default","alice@example.org","old-secret")))
                .isInstanceOf(com.baobab.core.exception.BaobabAuthenticationException.class);
        // The directory being unreachable does not stop the administrator either.
        org.mockito.Mockito.reset(lookup);
        org.mockito.Mockito.when(lookup.search(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(javax.naming.directory.SearchControls.class),org.mockito.ArgumentMatchers.<org.springframework.ldap.core.ContextMapper<NativeAdAuthenticationProvider.DirectoryIdentity>>any(),org.mockito.ArgumentMatchers.any(org.springframework.ldap.core.DirContextProcessor.class)))
                .thenThrow(new org.springframework.ldap.CommunicationException(new javax.naming.CommunicationException("down")));
        assertThat(provider.authenticate(new com.baobab.core.security.BaobabAuthenticationRequest("default","admin@example.org","admin-secret"))).isSameAs(admin);
        // A wrong Baobab password is a wrong password, not "the directory is down".
        org.mockito.Mockito.when(local.authenticate("default","admin@example.org","nope")).thenThrow(new org.springframework.security.authentication.BadCredentialsException("no"));
        assertThatThrownBy(()->provider.authenticate(new com.baobab.core.security.BaobabAuthenticationRequest("default","admin@example.org","nope")))
                .isInstanceOfSatisfying(com.baobab.core.exception.BaobabAuthenticationException.class,
                        e->assertThat(e.getReason()).isEqualTo(com.baobab.core.exception.BaobabAuthenticationException.Reason.INVALID_CREDENTIALS));
    }
    @Test void bindsTheExactMatchedEntryBeforeResolvingItsLocalIdentity() throws Exception {
        var context=org.mockito.Mockito.mock(org.springframework.ldap.core.support.LdapContextSource.class);
        var lookup=org.mockito.Mockito.mock(org.springframework.ldap.core.LdapTemplate.class);
        var users=org.mockito.Mockito.mock(BaobabIdentityUsers.class);
        var security=org.mockito.Mockito.mock(com.baobab.core.security.BaobabSecurityService.class);
        var env=new MockEnvironment().withProperty("baobab.security.authentication.ad.url","ldaps://directory.example.org")
                .withProperty("baobab.security.authentication.ad.bind-user","reader").withProperty("baobab.security.authentication.ad.bind-password","test-only");
        var provider=new NativeAdAuthenticationProvider(env,users,security,context,lookup);
        var profile=new com.baobab.core.security.BaobabUserProfile("stable-id","alice@example.org","Alice");
        String dn="CN=Alice,OU=People,DC=example,DC=org";
        org.mockito.Mockito.when(lookup.search(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(javax.naming.directory.SearchControls.class),org.mockito.ArgumentMatchers.<org.springframework.ldap.core.ContextMapper<NativeAdAuthenticationProvider.DirectoryIdentity>>any(),org.mockito.ArgumentMatchers.any(org.springframework.ldap.core.DirContextProcessor.class)))
                .thenReturn(java.util.List.of(new NativeAdAuthenticationProvider.DirectoryIdentity(dn,profile)));
        var bound=org.mockito.Mockito.mock(javax.naming.directory.DirContext.class);
        org.mockito.Mockito.when(context.getContext(dn,"correct-password")).thenReturn(bound);
        var user=new com.baobab.core.document.User(); user.setId(java.util.UUID.randomUUID());user.setEmail(profile.email());user.setEnabled(true);user.setStatus("Active");
        org.mockito.Mockito.when(users.find("ad","stable-id")).thenReturn(java.util.Optional.of(user));
        org.mockito.Mockito.when(security.resolveFreshSnapshot("default",profile.email())).thenReturn(new com.baobab.core.security.BaobabSecuritySnapshot("default",false,null,java.util.Map.of(),java.util.Map.of()));
        var identity=provider.authenticate(new com.baobab.core.security.BaobabAuthenticationRequest("default","alice@example.org","correct-password"));
        assertThat(identity.username()).isEqualTo(profile.email());
        org.mockito.Mockito.verify(context).getContext(dn,"correct-password");org.mockito.Mockito.verify(bound).close();
        org.mockito.Mockito.when(context.getContext(dn,"wrong-password")).thenThrow(new org.springframework.ldap.AuthenticationException(new javax.naming.AuthenticationException()));
        org.mockito.Mockito.clearInvocations(users);
        assertThatThrownBy(()->provider.authenticate(new com.baobab.core.security.BaobabAuthenticationRequest("default","alice@example.org","wrong-password")))
                .isInstanceOf(com.baobab.core.exception.BaobabAuthenticationException.class);
        org.mockito.Mockito.verifyNoInteractions(users);
    }
}
