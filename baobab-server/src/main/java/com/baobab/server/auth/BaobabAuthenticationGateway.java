package com.baobab.server.auth;

import com.baobab.core.security.*;
import org.springframework.beans.factory.ObjectProvider;

import java.util.function.Supplier;

/**
 * Resolve app providers at invocation time, after dynamic installed-app registration. Baobab's own provider is built
 * from the sign-in settings and can be built again when saved settings are applied, so no restart is needed.
 */
public class BaobabAuthenticationGateway {
    private final ObjectProvider<BaobabAuthenticationProvider> providers;
    private final Supplier<BaobabAuthenticationProvider> builder;
    private volatile BaobabAuthenticationProvider fallback;
    public BaobabAuthenticationGateway(ObjectProvider<BaobabAuthenticationProvider> providers,
                                       BaobabAuthenticationProvider fallback) {
        this.providers = providers; this.fallback = fallback; this.builder = () -> fallback;
    }
    public BaobabAuthenticationGateway(ObjectProvider<BaobabAuthenticationProvider> providers,
                                       Supplier<BaobabAuthenticationProvider> builder) {
        this.providers = providers; this.builder = builder; this.fallback = builder.get();
    }
    /** Builds Baobab's provider again from the current settings; sign-ins after this use it, sessions stay. */
    public synchronized void rebuild() { fallback = builder.get(); }
    public BaobabAuthenticatedUser authenticate(BaobabAuthenticationRequest request) {
        return current().authenticate(request);
    }
    public BaobabAuthenticationProvider current() { return providers.getIfAvailable(() -> fallback); }
}
