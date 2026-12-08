package com.baobab.server.auth;

import com.baobab.core.security.*;
import org.springframework.beans.factory.ObjectProvider;

/** Resolve app providers at invocation time, after dynamic installed-app registration. */
public class BaobabAuthenticationGateway {
    private final ObjectProvider<BaobabAuthenticationProvider> providers;
    private final BaobabAuthenticationProvider fallback;
    public BaobabAuthenticationGateway(ObjectProvider<BaobabAuthenticationProvider> providers,
                                       BaobabAuthenticationProvider fallback) {
        this.providers = providers; this.fallback = fallback;
    }
    public BaobabAuthenticatedUser authenticate(BaobabAuthenticationRequest request) {
        return current().authenticate(request);
    }
    public BaobabAuthenticationProvider current() { return providers.getIfAvailable(() -> fallback); }
}
