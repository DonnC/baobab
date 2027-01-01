package com.baobab.server.auth;

import static com.baobab.core.security.BaobabUserFields.*;

import com.baobab.core.exception.*;
import com.baobab.core.security.*;
import java.security.cert.CertificateException;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.naming.NamingException;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.ldap.BasicControl;
import javax.naming.ldap.Control;
import javax.net.ssl.SSLException;
import org.springframework.core.env.Environment;
import org.springframework.ldap.core.*;
import org.springframework.ldap.core.support.*;
import org.springframework.ldap.control.PagedResultsControlExchangeDirContextProcessor;
import org.springframework.ldap.control.AbstractRequestControlDirContextProcessor;
import org.springframework.ldap.support.LdapEncoder;
import javax.naming.directory.SearchControls;
import java.util.*;
import java.util.function.Consumer;

/** Optional read-only AD adapter. Sessions, local authorization and jobs remain framework-owned. */
public final class NativeAdAuthenticationProvider implements BaobabAuthenticationProvider {
    private static final String DOMAIN_SCOPE_OID="1.2.840.113556.1.4.1339";
    private static final String PREFIX="baobab.security.authentication.ad.";
    private final LdapContextSource context;
    private final LdapTemplate ldap;
    private final BaobabIdentityUsers users;
    private final BaobabSecurityService security;
    private final LocalBaobabCredentials local;
    private final String tenant, source, base, filter;
    private final boolean domainScope;
    public NativeAdAuthenticationProvider(Environment env, BaobabIdentityUsers users, BaobabSecurityService security) {
        this(env,users,security,null,null,null);
    }
    public NativeAdAuthenticationProvider(Environment env, BaobabIdentityUsers users, BaobabSecurityService security, LocalBaobabCredentials local) {
        this(env,users,security,local,null,null);
    }
    NativeAdAuthenticationProvider(Environment env,BaobabIdentityUsers users,BaobabSecurityService security,
            LdapContextSource suppliedContext,LdapTemplate suppliedLookup) {
        this(env,users,security,null,suppliedContext,suppliedLookup);
    }
    NativeAdAuthenticationProvider(Environment env,BaobabIdentityUsers users,BaobabSecurityService security,LocalBaobabCredentials local,
            LdapContextSource suppliedContext,LdapTemplate suppliedLookup) {
        this.users=users; this.security=security; this.local=local;
        tenant=env.getProperty(PREFIX+"tenant","default"); source=env.getProperty(PREFIX+"source","ad");
        base=env.getProperty(PREFIX+"search-base","");
        filter=env.getProperty(PREFIX+"user-filter","(&(objectClass=user)(!(objectClass=computer))(mail=*))");
        domainScope=env.getProperty(PREFIX+"domain-scope",Boolean.class,true);
        String url=env.getProperty(PREFIX+"url","");
        if(!url.startsWith("ldaps://")) throw new BaobabConfigurationException("AD requires an ldaps:// URL with trusted TLS");
        String bind=env.getProperty(PREFIX+"bind-user",""); String password=env.getProperty(PREFIX+"bind-password","");
        if(bind.isBlank() || password.isBlank()) throw new BaobabConfigurationException("AD lookup needs configured read-only bind credentials");
        context=suppliedContext==null?new LdapContextSource():suppliedContext; context.setUrl(url); context.setBase(env.getProperty(PREFIX+"base",""));
        context.setUserDn(bind); context.setPassword(password); context.setPooled(false);
        context.setBaseEnvironmentProperties(Map.of("com.sun.jndi.ldap.connect.timeout", "5000", "com.sun.jndi.ldap.read.timeout", "10000", "java.naming.ldap.attributes.binary", "objectGUID",
                "java.naming.ldap.factory.socket", DirectorySocketFactory.class.getName()));
        context.afterPropertiesSet(); ldap=suppliedLookup==null?new LdapTemplate(context):suppliedLookup;
        // Restrict the configured naming context explicitly; never swallow partial-result/referral failures.
    }
    @Override public String source() { return source; }
    /** The workspace directory users belong to. */
    public String tenant() { return tenant; }
    @Override public Set<Capability> capabilities() { return Set.of(Capability.LOGIN,Capability.FIND_USER,Capability.SEARCH_USERS,Capability.REFETCH,Capability.SYNC); }
    private void tenant(String value) { if(!tenant.equals(value)) throw new BaobabAuthenticationException(BaobabAuthenticationException.Reason.INVALID_CREDENTIALS,"Invalid credentials or identity"); }
    /**
     * Directory first. Accounts the directory has not linked that have a Baobab password (the built-in administrator,
     * developers, service accounts) still sign in with it when the directory refuses or cannot be reached, so the
     * directory being down or its certificate changing never locks everyone out. Linked people never fall back, and a
     * directory refusal of a known account (locked, disabled, expired) is final.
     */
    @Override public BaobabAuthenticatedUser authenticate(BaobabAuthenticationRequest request) {
        try { return authenticateDirectory(request); }
        catch(BaobabAuthenticationException refused) {
            if(local==null || refused.getReason()==BaobabAuthenticationException.Reason.ACCOUNT_BLOCKED || request.password()==null || request.password().isEmpty()) throw refused;
            boolean linked=TenantContext.callAs(TenantContext.system(tenant),()->users.isLinked(request.username()));
            if(linked) throw refused;
            if(!local.hasPassword(request.tenantId(),request.username())) throw refused;
            try { return local.authenticate(request.tenantId(),request.username(),request.password()); }
            catch(RuntimeException wrongPassword) { throw rejected(); }
        }
    }
    private BaobabAuthenticatedUser authenticateDirectory(BaobabAuthenticationRequest request) {
        tenant(request.tenantId());
        if(request.password()==null || request.password().isEmpty()) throw rejected();
        String login=request.username();
        DirContext bound=null;
        try {
            var found=ldap.search(base,loginFilter(login),controls(2),(ContextMapper<DirectoryIdentity>) entry->{
                var user=(DirContextOperations)entry;
                return new DirectoryIdentity(user.getNameInNamespace(),profile(user.getAttributes("")));
            },searchProcessor(null));
            if(found.size()!=1) throw rejected();
            var matched=found.get(0);
            // Bind the exact entry whose profile was found; never map a separately bound principal by caller text.
            bound=context.getContext(matched.dn(),request.password());
            var profile=matched.profile();
            return TenantContext.callAs(TenantContext.system(tenant),()->{
                // First sign-in enrols the person, or links an account an administrator added with the same email.
                var user=users.find(source,profile.externalId()).orElseGet(()->users.upsert(source,profile));
                if(!Boolean.TRUE.equals(user.getEnabled()) || !STATUS_ACTIVE.equals(user.getStatus())
                        || Boolean.FALSE.equals(user.getData().get(BaobabUserFields.LOGIN_ENABLED))) throw rejected();
                var snapshot=security.resolveFreshSnapshot(tenant,user.getEmail());
                return new BaobabAuthenticatedUser(user.getId().toString(),user.getEmail(),user.getEmail(),user.getDisplayName(),
                        tenant,Set.copyOf(snapshot.roles()),Map.of("source",source,BaobabUserFields.LOCAL_AUTHORIZATION_USER_ID,user.getId().toString()));
            });
        } catch(org.springframework.ldap.AuthenticationException error) { throw refusedBy(error); }
        catch(org.springframework.ldap.NamingException error) { throw unavailable(error); }
        finally { if(bound!=null) try { bound.close(); } catch(NamingException ignored) { } }
    }
    record DirectoryIdentity(String dn,BaobabUserProfile profile) {}
    String loginFilter(String name) {
        String value=LdapEncoder.filterEncode(name);
        return "(&"+filter+"(|(mail="+value+")(userPrincipalName="+value+")(sAMAccountName="+value+")))";
    }
    @Override public Optional<BaobabUserProfile> findUser(String tenant,String externalId) {
        tenant(tenant);
        if(externalId.contains("@")) {
            try {
                var found=ldap.search(base,loginFilter(externalId),controls(2),this::profile,searchProcessor(null));
                if(found.size()>1) throw new BaobabAuthenticationException(BaobabAuthenticationException.Reason.IDENTITY_CONFLICT,"Directory identity is ambiguous");
                return found.stream().findFirst();
            } catch(org.springframework.ldap.NamingException error) { throw unavailable(error); }
        }
        byte[] guid;
        try { guid=Base64.getUrlDecoder().decode(externalId); }
        catch(IllegalArgumentException error) { throw new BaobabValidationException("Invalid AD external ID",error); }
        if(guid.length!=16) throw new BaobabValidationException("Invalid AD external ID");
        StringBuilder encoded=new StringBuilder(); for(byte b:guid) encoded.append(String.format("\\%02x",b&255));
        try {
            var found=ldap.search(base,"(&"+filter+"(objectGUID="+encoded+"))",controls(2),this::profile,searchProcessor(null));
            if(found.size()>1) throw new BaobabAuthenticationException(BaobabAuthenticationException.Reason.IDENTITY_CONFLICT,"Directory identity is ambiguous");
            return found.stream().findFirst();
        } catch(org.springframework.ldap.NamingException error) { throw unavailable(error); }
    }
    @Override public BaobabUserProfile refetch(String tenant,String externalId) {
        return findUser(tenant,externalId).orElseThrow(()->new BaobabNotFoundException("Directory user",externalId));
    }
    @Override public BaobabUserPage searchUsers(BaobabUserQuery query) {
        tenant(query.tenantId());
        if(query.cursor()!=null) throw new BaobabValidationException("AD search has no durable paging cursor; use background sync for all users");
        try {
            // A single bounded page; its connection-scoped cookie is deliberately not exposed as a durable cursor.
            return SingleContextSource.doWithSingleContext(context, operations->{
                var page=new PagedResultsControlExchangeDirContextProcessor(query.limit());
                var result=operations.search(base,searchFilter(query.search()),controls(0),this::profile,searchProcessor(page));
                return new BaobabUserPage(result,null,page.hasMore());
            });
        } catch(org.springframework.ldap.NamingException error) { throw unavailable(error); }
    }
    @Override public void sync(BaobabUserQuery query, Consumer<List<BaobabUserProfile>> batch) {
        tenant(query.tenantId());
        try {
            SingleContextSource.doWithSingleContext(context,operations->{
                var page=new PagedResultsControlExchangeDirContextProcessor(query.limit());
                do {
                    if(Thread.currentThread().isInterrupted()) throw new BaobabAuthenticationException(BaobabAuthenticationException.Reason.UNAVAILABLE,"Directory sync interrupted");
                    batch.accept(operations.search(base,searchFilter(query.search()),controls(0),this::profile,searchProcessor(page)));
                } while(page.hasMore());
                return null;
            });
        } catch(org.springframework.ldap.NamingException error) { throw unavailable(error); }
    }
    DirContextProcessor searchProcessor(DirContextProcessor paging) {
        var processors=new AggregateDirContextProcessor();
        if(domainScope) processors.addDirContextProcessor(new AbstractRequestControlDirContextProcessor() {
            @Override public Control createRequestControl() {
                return new BasicControl(DOMAIN_SCOPE_OID,true,null);
            }
            @Override public void postProcess(DirContext ignored) { }
        });
        if(paging!=null) processors.addDirContextProcessor(paging);
        return processors;
    }
    private String searchFilter(String search) {
        if(search==null || search.isBlank()) return filter;
        String escaped=LdapEncoder.filterEncode(search);
        return "(&"+filter+"(|(mail=*"+escaped+"*)(displayName=*"+escaped+"*)))";
    }
    private SearchControls controls(int count) {
        var controls=new SearchControls(); controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        controls.setCountLimit(count); controls.setTimeLimit(10000);
        controls.setReturningAttributes(new String[]{"objectGUID","mail","givenName","sn","mobile","userAccountControl","msDS-User-Account-Control-Computed"});
        return controls;
    }
    BaobabUserProfile profile(Attributes attributes) throws NamingException {
        Object raw=attributes.get("objectGUID")==null?null:attributes.get("objectGUID").get();
        if(!(raw instanceof byte[] guid) || guid.length!=16) throw new BaobabValidationException("Directory user has no stable objectGUID");
        long flags=Long.parseLong(value(attributes,"userAccountControl","0"));
        // Only "account disabled" counts. A lockout after wrong passwords clears by itself in the directory, so it is
        // reported at sign-in and never copied onto the Baobab user.
        boolean enabled=(flags&2)==0;
        return new BaobabUserProfile(Base64.getUrlEncoder().withoutPadding().encodeToString(guid),value(attributes,"mail",null),
                value(attributes,"givenName",null),value(attributes,"sn",null),value(attributes,"mobile",null),enabled,Map.of());
    }
    private static String value(Attributes attrs,String key,String fallback) throws NamingException {
        var value=attrs.get(key); return value==null?fallback:Objects.toString(value.get(),fallback);
    }
    /** Active Directory's reason for a refused bind ("data 775" and so on), worded for the person signing in. */
    static BaobabAuthenticationException refusedBy(Exception error) {
        var code=Pattern.compile("data ([0-9a-fA-F]{3})").matcher(Objects.toString(error.getMessage(),""));
        String message=!code.find()?null:switch(code.group(1).toLowerCase(Locale.ROOT)) {
            case "775" -> "Your directory account is locked after too many wrong passwords. Try again later, or ask IT to unlock it.";
            case "533" -> "Your directory account is disabled. Ask IT.";
            case "532", "773" -> "Your directory password has expired or must be changed. Change it on your work computer, then sign in again.";
            case "701" -> "Your directory account has expired. Ask IT.";
            case "530", "531" -> "Your directory account may not sign in at this time or from here. Ask IT.";
            default -> null;
        };
        return message==null?rejected():new BaobabAuthenticationException(BaobabAuthenticationException.Reason.ACCOUNT_BLOCKED,message);
    }
    private static BaobabAuthenticationException rejected() { return new BaobabAuthenticationException(BaobabAuthenticationException.Reason.INVALID_CREDENTIALS,"Invalid credentials or identity"); }
    private static BaobabAuthenticationException unavailable(Exception cause) {
        for(Throwable t=cause;t!=null;t=t.getCause())
            if(t instanceof SSLException || t instanceof CertificateException)
                return new BaobabAuthenticationException(BaobabAuthenticationException.Reason.UNAVAILABLE,
                        "Signing in with the directory does not work: its certificate is not trusted or does not match the address. An administrator can fix this with Check connection in the directory settings.",cause);
        return new BaobabAuthenticationException(BaobabAuthenticationException.Reason.UNAVAILABLE,"The directory cannot be reached right now. Try again later.",cause);
    }
}
