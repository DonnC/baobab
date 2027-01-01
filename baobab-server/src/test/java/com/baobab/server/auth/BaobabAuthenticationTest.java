package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationRequest;
import java.util.HashMap;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class BaobabAuthenticationTest {
    private final BaobabAuthenticatedUser user = new BaobabAuthenticatedUser(
            "external-123", "alice", "alice@example.org", "Alice", "tenant-alpha",
            Set.of("Developer"), Map.of("department", "Operations"));

    @Test void credentialsAreNeverIncludedInDiagnostics() {
        assertFalse(new BaobabAuthenticationRequest("tenant-alpha", "alice", "top-secret").toString().contains("top-secret"));
    }
    @Test void uniformIdentityHasStableSpringPrincipalName() {
        var authentication = new UsernamePasswordAuthenticationToken(user, null, List.of());
        assertEquals("alice", authentication.getName());
    }
    @Test void metadataAllowsOptionalNullValuesAndDoesNotRetainMutableInputMap() {
        var metadata = new HashMap<String, Object>();
        metadata.put("optional", null);
        var identity = new BaobabAuthenticatedUser("id", "alice", null, null, "default", Set.of(), metadata);
        metadata.put("later", "change");
        assertTrue(identity.metadata().containsKey("optional"));
        assertFalse(identity.metadata().containsKey("later"));
        assertThrows(UnsupportedOperationException.class, () -> identity.metadata().put("extra", "value"));
    }
    @Test void springAdapterPreservesPasswordAndMapsAuthorities() {
        var adapter = new SpringBaobabAuthenticationProvider(authentication -> {
            assertEquals(" password ", authentication.getCredentials());
            return new UsernamePasswordAuthenticationToken("alice", null,
                    List.of(new SimpleGrantedAuthority("ROLE_Developer")));
        }, "tenant-alpha");
        var result = adapter.authenticate(new BaobabAuthenticationRequest("tenant-alpha", "alice", " password "));
        assertEquals(Set.of("Developer"), result.roles());
        assertEquals("tenant-alpha", result.tenantId());
        assertTrue(result.metadata().isEmpty());
    }
    @Test void springAdapterRejectsUnauthenticatedResults() {
        var adapter = new SpringBaobabAuthenticationProvider(authentication -> authentication);
        assertThrows(BadCredentialsException.class, () -> adapter.authenticate(
                new BaobabAuthenticationRequest("default", "alice", "bad")));
    }
    @Test void springStoreDoesNotGrantMembershipOfArbitraryTenants() {
        var adapter = new SpringBaobabAuthenticationProvider(authentication ->
                new UsernamePasswordAuthenticationToken("alice", null, List.of(new SimpleGrantedAuthority("ROLE_Developer"))));
        assertThrows(BadCredentialsException.class, () -> adapter.authenticate(
                new BaobabAuthenticationRequest("other-tenant", "alice", "password")));
    }
}
