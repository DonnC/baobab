package com.baobab.core.security;

import java.util.Optional;

public final class BaobabSecurityContextHolder {

    private static final ThreadLocal<BaobabSecuritySnapshot> CURRENT = new ThreadLocal<>();

    private BaobabSecurityContextHolder() {
    }

    public static void set(BaobabSecuritySnapshot snapshot) {
        CURRENT.set(snapshot);
    }

    public static Optional<BaobabSecuritySnapshot> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static void clear() {
        CURRENT.remove();
    }
}
