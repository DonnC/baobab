package com.baobab.server.auth;

import com.baobab.core.security.*;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.util.Map;
import java.util.stream.Collectors;

/** Adapts a user-supplied Spring AuthenticationManager to the Baobab identity contract. */
public class SpringBaobabAuthenticationProvider implements BaobabAuthenticationProvider {
    private final AuthenticationManager manager;
    private final String tenant;
    public SpringBaobabAuthenticationProvider(AuthenticationManager manager) { this(manager, "default"); }
    public SpringBaobabAuthenticationProvider(AuthenticationManager manager, String tenant) { this.manager = manager; this.tenant = tenant; }
    @Override public String source() { return "spring"; }
    @Override public BaobabAuthenticatedUser authenticate(BaobabAuthenticationRequest request) {
        var input = UsernamePasswordAuthenticationToken.unauthenticated(request.username(), request.password());
        input.setDetails(Map.of("tenantId", request.tenantId()));
        var authentication = manager.authenticate(input);
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new BadCredentialsException("Invalid credentials");
        }
        if (authentication.getPrincipal() instanceof BaobabAuthenticatedUser identity) return identity;
        // A global Spring user store cannot implicitly authorize membership of every requested tenant.
        if (!tenant.equals(request.tenantId())) throw new BadCredentialsException("Invalid tenant");
        String username = authentication.getName();
        return new BaobabAuthenticatedUser(username, username, username.contains("@") ? username : null,
                username, request.tenantId(), authentication.getAuthorities().stream()
                        // Spring records how someone signed in as an authority; it is not a role.
                        .filter(authority -> !(authority instanceof FactorGrantedAuthority))
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .collect(Collectors.toSet()), Map.of());
    }
}
