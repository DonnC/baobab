package com.baobab.core.security;

import com.baobab.core.context.BaobabExecution;

import java.util.Optional;

/** The permissions of the user the running work belongs to. */
public final class BaobabSecurityContextHolder {

    private BaobabSecurityContextHolder() {
    }

    public static Optional<BaobabSecuritySnapshot> current() {
        return Optional.ofNullable(BaobabExecution.current().permissions());
    }
}
