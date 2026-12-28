package com.baobab.server.sso;

import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Checks a Server app's secret against its current one and, for a while after a new one was made, its previous one
 * (both stored as hashes, separated by {@link #SEPARATOR}). Nothing is re-encoded on the way, so the stored values
 * stay as they are.
 */
final class OverlapSecrets implements PasswordEncoder {

    static final String SEPARATOR = "\n";

    private final PasswordEncoder passwords;

    OverlapSecrets(PasswordEncoder passwords) {
        this.passwords = passwords;
    }

    @Override
    public String encode(CharSequence raw) {
        return passwords.encode(raw);
    }

    @Override
    public boolean matches(CharSequence raw, String encoded) {
        if (raw == null || encoded == null) return false;
        for (String hash : encoded.split(SEPARATOR)) {
            try {
                if (passwords.matches(raw, hash)) return true;
            } catch (IllegalArgumentException notAHash) {
                // "none": the app has no secret yet.
            }
        }
        return false;
    }

    @Override
    public boolean upgradeEncoding(String encoded) {
        return false;
    }
}
