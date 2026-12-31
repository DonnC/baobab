package com.baobab.core.security;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Where a site's secret-field keys come from. The default is the site's key folder, which Baobab creates and backups
 * carry, or {@code BAOBAB_SECRET_KEY}; a deployment can supply its own bean instead. Keys never live in the database.
 */
public interface BaobabSecretKeys {

    /** The key new values are encrypted with, if the site has one. */
    Optional<Key> current();

    /** A key by its id, so values written with an earlier key still open. */
    default Optional<Key> find(String id) {
        return current().filter(key -> key.id().equals(id));
    }

    /** Creates the current key when this source can and has none yet; returns the current key either way. */
    default Optional<Key> provision() {
        return current();
    }

    /**
     * Makes a new current key; the previous one stays, so values it encrypted still open until they are encrypted
     * again. Sources whose keys the deployment supplies cannot, and say so.
     */
    default Key rotate() {
        throw new com.baobab.core.exception.BaobabConfigurationException("The site key comes from " + describe()
                + ", which the deployment manages: supply a new key there, keep the old one available, then re-encrypt.");
    }

    /** Whether {@link #rotate} can make a new key here. */
    default boolean rotatable() {
        return false;
    }

    /** The ids of every key this source holds, the current one included. */
    default java.util.Set<String> ids() {
        return current().map(key -> java.util.Set.of(key.id())).orElse(java.util.Set.of());
    }

    /**
     * Takes keys out of use: no longer loaded at the next start. Never the current key. Returns the ids taken out;
     * sources that cannot retire keys return none.
     */
    default java.util.List<String> retire(java.util.Collection<String> ids) {
        return java.util.List.of();
    }

    /** Where the keys come from, for messages. Never the key itself. */
    default String describe() {
        return getClass().getSimpleName();
    }

    /** 32 key bytes and their id: the first 16 hex digits of their SHA-256, safe to log and to store. */
    record Key(String id, byte[] material) {
        public Key {
            if (material == null || material.length != 32) {
                throw new IllegalArgumentException("A secret key must be 32 bytes");
            }
            material = material.clone();
        }

        public static Key of(byte[] material) {
            return new Key(fingerprint(material), material);
        }

        public static String fingerprint(byte[] material) {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(material)).substring(0, 16);
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        @Override public byte[] material() { return material.clone(); }
        @Override public boolean equals(Object other) { return other instanceof Key key && key.id.equals(id) && Arrays.equals(key.material, material); }
        @Override public int hashCode() { return id.hashCode(); }
        @Override public String toString() { return "Key[" + id + "]"; }
    }
}
