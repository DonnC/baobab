package com.baobab.server.auth;

import com.baobab.core.document.User;
import com.baobab.core.exception.BaobabAuthenticationException;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabAuthenticationRequest;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.security.BaobabUserProfile;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import javax.naming.AuthenticationException;
import javax.naming.CommunicationException;
import javax.naming.directory.DirContext;
import javax.naming.directory.SearchControls;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.ldap.control.AbstractRequestControlDirContextProcessor;
import org.springframework.ldap.control.PagedResultsControlExchangeDirContextProcessor;
import org.springframework.ldap.core.ContextMapper;
import org.springframework.ldap.core.DirContextProcessor;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.ldap.core.support.AggregateDirContextProcessor;
import org.springframework.ldap.core.support.LdapContextSource;
import org.springframework.mock.env.MockEnvironment;
import javax.naming.directory.BasicAttributes;
import java.util.Base64;
import org.springframework.security.authentication.BadCredentialsException;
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
                .isInstanceOf(BaobabConfigurationException.class);
    }
    @Test void refusedBindsSayWhyInPlainWords() {
        Function<String,BaobabAuthenticationException> refused=data->NativeAdAuthenticationProvider.refusedBy(
                new RuntimeException("[LDAP: error code 49 - 80090308: LdapErr: DSID-0C09044E, comment: AcceptSecurityContext error, data "+data+", v4563]"));
        assertThat(refused.apply("775").getMessage()).contains("locked");
        assertThat(refused.apply("775").getReason()).isEqualTo(BaobabAuthenticationException.Reason.ACCOUNT_BLOCKED);
        assertThat(refused.apply("775").getStatusCode()).isEqualTo(403);
        assertThat(refused.apply("533").getMessage()).contains("disabled");
        assertThat(refused.apply("773").getMessage()).contains("password");
        assertThat(refused.apply("532").getMessage()).contains("expired");
        // A wrong password, or a code we do not know, gives nothing away.
        assertThat(refused.apply("52e").getReason()).isEqualTo(BaobabAuthenticationException.Reason.INVALID_CREDENTIALS);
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
        assertThat(provider.capabilities()).doesNotContain(BaobabAuthenticationProvider.Capability.REGISTER);
    }
    @Test void domainScopeAndPagingAreCombinedWithoutSuppressingIncompleteResults() throws Exception {
        var provider=provider();
        var paging=new PagedResultsControlExchangeDirContextProcessor(25);
        var chain=(AggregateDirContextProcessor)provider.searchProcessor(paging);
        assertThat(chain.getDirContextProcessors()).hasSize(2).contains(paging);
        var scope=(AbstractRequestControlDirContextProcessor)chain.getDirContextProcessors().get(0);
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
        var chain=(AggregateDirContextProcessor)provider.searchProcessor(null);
        assertThat(chain.getDirContextProcessors()).isEmpty();
    }
    @Test void accountsTheDirectoryHasNotLinkedKeepTheirBaobabPasswordButLinkedPeopleDoNot() {
        var context=Mockito.mock(LdapContextSource.class);
        var lookup=Mockito.mock(LdapTemplate.class);
        var users=Mockito.mock(BaobabIdentityUsers.class);
        var local=Mockito.mock(LocalBaobabCredentials.class);
        var env=new MockEnvironment().withProperty("baobab.security.authentication.ad.url","ldaps://directory.example.org")
                .withProperty("baobab.security.authentication.ad.bind-user","reader").withProperty("baobab.security.authentication.ad.bind-password","test-only");
        var provider=new NativeAdAuthenticationProvider(env,users,null,local,context,lookup);
        // The directory does not know the built-in administrator.
        Mockito.when(lookup.search(ArgumentMatchers.anyString(),ArgumentMatchers.anyString(),
                ArgumentMatchers.any(SearchControls.class),ArgumentMatchers.<ContextMapper<NativeAdAuthenticationProvider.DirectoryIdentity>>any(),ArgumentMatchers.any(DirContextProcessor.class)))
                .thenReturn(List.of());
        var admin=new BaobabAuthenticatedUser("1","admin@example.org","admin@example.org","Admin","default",Set.of(),Map.of());
        Mockito.when(local.hasPassword(ArgumentMatchers.eq("default"),ArgumentMatchers.anyString())).thenReturn(true);
        Mockito.when(local.authenticate("default","admin@example.org","admin-secret")).thenReturn(admin);
        assertThat(provider.authenticate(new BaobabAuthenticationRequest("default","admin@example.org","admin-secret"))).isSameAs(admin);
        // Someone the directory linked cannot use a Baobab password instead.
        Mockito.when(users.isLinked("alice@example.org")).thenReturn(true);
        Mockito.when(local.authenticate("default","alice@example.org","old-secret")).thenReturn(admin);
        assertThatThrownBy(()->provider.authenticate(new BaobabAuthenticationRequest("default","alice@example.org","old-secret")))
                .isInstanceOf(BaobabAuthenticationException.class);
        // The directory being unreachable does not stop the administrator either.
        Mockito.reset(lookup);
        Mockito.when(lookup.search(ArgumentMatchers.anyString(),ArgumentMatchers.anyString(),
                ArgumentMatchers.any(SearchControls.class),ArgumentMatchers.<ContextMapper<NativeAdAuthenticationProvider.DirectoryIdentity>>any(),ArgumentMatchers.any(DirContextProcessor.class)))
                .thenThrow(new org.springframework.ldap.CommunicationException(new CommunicationException("down")));
        assertThat(provider.authenticate(new BaobabAuthenticationRequest("default","admin@example.org","admin-secret"))).isSameAs(admin);
        // A wrong Baobab password is a wrong password, not "the directory is down".
        Mockito.when(local.authenticate("default","admin@example.org","nope")).thenThrow(new BadCredentialsException("no"));
        assertThatThrownBy(()->provider.authenticate(new BaobabAuthenticationRequest("default","admin@example.org","nope")))
                .isInstanceOfSatisfying(BaobabAuthenticationException.class,
                        e->assertThat(e.getReason()).isEqualTo(BaobabAuthenticationException.Reason.INVALID_CREDENTIALS));
    }
    @Test void bindsTheExactMatchedEntryBeforeResolvingItsLocalIdentity() throws Exception {
        var context=Mockito.mock(LdapContextSource.class);
        var lookup=Mockito.mock(LdapTemplate.class);
        var users=Mockito.mock(BaobabIdentityUsers.class);
        var security=Mockito.mock(BaobabSecurityService.class);
        var env=new MockEnvironment().withProperty("baobab.security.authentication.ad.url","ldaps://directory.example.org")
                .withProperty("baobab.security.authentication.ad.bind-user","reader").withProperty("baobab.security.authentication.ad.bind-password","test-only");
        var provider=new NativeAdAuthenticationProvider(env,users,security,context,lookup);
        var profile=new BaobabUserProfile("stable-id","alice@example.org","Alice");
        String dn="CN=Alice,OU=People,DC=example,DC=org";
        Mockito.when(lookup.search(ArgumentMatchers.anyString(),ArgumentMatchers.anyString(),
                ArgumentMatchers.any(SearchControls.class),ArgumentMatchers.<ContextMapper<NativeAdAuthenticationProvider.DirectoryIdentity>>any(),ArgumentMatchers.any(DirContextProcessor.class)))
                .thenReturn(List.of(new NativeAdAuthenticationProvider.DirectoryIdentity(dn,profile)));
        var bound=Mockito.mock(DirContext.class);
        Mockito.when(context.getContext(dn,"correct-password")).thenReturn(bound);
        var user=new User(); user.setId(UUID.randomUUID());user.setEmail(profile.email());user.setEnabled(true);user.setStatus("Active");
        Mockito.when(users.find("ad","stable-id")).thenReturn(Optional.of(user));
        Mockito.when(security.resolveFreshSnapshot("default",profile.email())).thenReturn(new BaobabSecuritySnapshot("default",false,null,Map.of(),Map.of()));
        var identity=provider.authenticate(new BaobabAuthenticationRequest("default","alice@example.org","correct-password"));
        assertThat(identity.username()).isEqualTo(profile.email());
        Mockito.verify(context).getContext(dn,"correct-password");Mockito.verify(bound).close();
        Mockito.when(context.getContext(dn,"wrong-password")).thenThrow(new org.springframework.ldap.AuthenticationException(new AuthenticationException()));
        Mockito.clearInvocations(users);
        assertThatThrownBy(()->provider.authenticate(new BaobabAuthenticationRequest("default","alice@example.org","wrong-password")))
                .isInstanceOf(BaobabAuthenticationException.class);
        Mockito.verifyNoInteractions(users);
    }
}
