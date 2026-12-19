package com.baobab.core.security;

import java.security.SecureRandom;
import java.util.Base64;

/** Compact, independent API identifiers and secrets; prefixes carry no entropy. */
public final class BaobabApiKeys {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int KEY_BYTES = 12;
    private static final int SECRET_BYTES = 20;
    private BaobabApiKeys() {}
    public static String newKey() { return "bbk_" + random(KEY_BYTES); }
    public static String newSecret() { return "bbs_" + random(SECRET_BYTES); }
    private static String random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
