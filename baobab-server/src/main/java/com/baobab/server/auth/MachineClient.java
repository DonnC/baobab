package com.baobab.server.auth;

import com.baobab.core.security.BaobabSecuritySnapshot;

import java.security.Principal;

/** A user signed in with its API credentials for one request. */
public record MachineClient(String name, String tenant, BaobabSecuritySnapshot snapshot) implements Principal {
    @Override
    public String getName() {
        return name;
    }
}
