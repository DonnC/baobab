package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabValidationException;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Encrypts a backup with a passphrase, so a copied backup does not hand over the site key and the data it opens.
 * AES-256-GCM in 1 MiB chunks, each with its own nonce and its place and "last" mark bound in, so a chunk cannot be
 * moved, dropped or cut off unnoticed; the key comes from the passphrase with PBKDF2-HMAC-SHA256. Large backups stream
 * without being held in memory. The passphrase comes from {@code BAOBAB_BACKUP_PASSPHRASE} or is asked for.
 */
final class BackupCipher {
    static final String ENVIRONMENT_VARIABLE = "BAOBAB_BACKUP_PASSPHRASE";
    static final String EXTENSION = ".zip.enc";
    static final int MIN_LENGTH = 12;
    private static final byte[] MAGIC = "BAOBAB-BACKUP-1\n".getBytes(StandardCharsets.US_ASCII);
    private static final int ITERATIONS = 600_000;
    private static final int CHUNK = 1 << 20;
    private static final int LAST = 0x80000000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private BackupCipher() { }

    /** The passphrase set for this machine, or null: then backups are written plain unless one is asked for. */
    static char[] fromEnvironment() {
        String value = System.getenv(ENVIRONMENT_VARIABLE);
        if (value == null || value.isEmpty()) return null;
        return checked(value.toCharArray());
    }

    /** The environment's passphrase, else asks for one (twice when making a backup). */
    static char[] passphrase(boolean confirm) {
        char[] set = fromEnvironment();
        if (set != null) return set;
        if (System.console() == null) {
            throw new BaobabValidationException("Set " + ENVIRONMENT_VARIABLE + " to the backup passphrase; there is no terminal to ask for it.");
        }
        char[] first = System.console().readPassword("Backup passphrase: ");
        if (first == null) throw new BaobabValidationException("No passphrase was given.");
        if (confirm) {
            checked(first);
            char[] again = System.console().readPassword("Again: ");
            if (again == null || !Arrays.equals(first, again)) throw new BaobabValidationException("The two passphrases differ.");
            Terminal.say("Keep this passphrase somewhere other than the server: without it the backup cannot be restored.");
        }
        return first;
    }

    /** The size of a file of {@code plain} bytes once sealed: the header, then each chunk's length and tag. */
    static long sealedSize(long plain) {
        long chunks = Math.max(1, (plain + CHUNK - 1) / CHUNK);
        return MAGIC.length + 16 + 4 + 8 + plain + chunks * (4 + 16);
    }

    static boolean isEncrypted(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            return Arrays.equals(in.readNBytes(MAGIC.length), MAGIC);
        } catch (IOException unreadable) {
            return false;
        }
    }

    /**
     * One passphrase for the many files of a backup: the key is derived once, with one salt, so a backup of thousands of
     * files does not pay the slow key derivation for each. A later backup made with the same passphrase reuses the salt
     * ({@link #sealer(char[], String, String)}), so files it links from the earlier one open with the same key.
     */
    static final class Sealer {
        private final byte[] salt;
        private final SecretKeySpec key;

        private Sealer(byte[] salt, SecretKeySpec key) {
            this.salt = salt;
            this.key = key;
        }

        /** The salt, for the backup's manifest. */
        String salt() {
            return java.util.Base64.getEncoder().encodeToString(salt);
        }

        /** Proves the passphrase without revealing it: a later backup compares it before linking files from this one. */
        String check() {
            try {
                javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
                mac.init(key);
                return java.util.Base64.getEncoder().encodeToString(mac.doFinal("baobab-backup-check".getBytes(StandardCharsets.US_ASCII)));
            } catch (GeneralSecurityException failure) {
                throw new IllegalStateException("Backup encryption failed", failure);
            }
        }
    }

    static Sealer sealer(char[] passphrase) {
        byte[] salt = random(16);
        return new Sealer(salt, derive(checked(passphrase), salt, ITERATIONS));
    }

    /** A sealer with an earlier backup's salt when the passphrase matches its check; otherwise null. */
    static Sealer sealer(char[] passphrase, String salt, String check) {
        if (salt == null || check == null) return null;
        byte[] bytes = java.util.Base64.getDecoder().decode(salt);
        Sealer same = new Sealer(bytes, derive(passphrase, bytes, ITERATIONS));
        return java.security.MessageDigest.isEqual(same.check().getBytes(StandardCharsets.US_ASCII), check.getBytes(StandardCharsets.US_ASCII)) ? same : null;
    }

    /** Opens the files of one backup, deriving each salt's key once. */
    static final class Opener {
        private final char[] passphrase;
        private final java.util.Map<String, SecretKeySpec> keys = new java.util.HashMap<>();

        Opener(char[] passphrase) {
            this.passphrase = passphrase;
        }

        private SecretKeySpec key(byte[] salt, int iterations) {
            return keys.computeIfAbsent(java.util.Base64.getEncoder().encodeToString(salt) + ":" + iterations, ignored -> derive(passphrase, salt, iterations));
        }
    }

    /** Wraps {@code out} so what is written to it is stored encrypted. Closing it writes the last chunk. */
    static OutputStream encrypting(OutputStream out, char[] passphrase) throws IOException {
        return encrypting(out, sealer(passphrase));
    }

    static OutputStream encrypting(OutputStream out, Sealer sealer) throws IOException {
        byte[] salt = sealer.salt, prefix = random(8);
        ByteBuffer header = ByteBuffer.allocate(MAGIC.length + 16 + 4 + 8).put(MAGIC).put(salt).putInt(ITERATIONS).put(prefix);
        byte[] head = header.array();
        out.write(head);
        SecretKeySpec key = sealer.key;
        return new FilterOutputStream(out) {
            private final ByteArrayOutputStream buffer = new ByteArrayOutputStream(CHUNK);
            private int counter;
            private boolean closed;

            @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

            @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                while (length > 0) {
                    if (buffer.size() == CHUNK) flushChunk(false);
                    int take = Math.min(length, CHUNK - buffer.size());
                    buffer.write(bytes, offset, take);
                    offset += take;
                    length -= take;
                }
            }

            private void flushChunk(boolean last) throws IOException {
                byte[] plain = buffer.toByteArray();
                buffer.reset();
                byte[] sealed = crypt(Cipher.ENCRYPT_MODE, key, prefix, counter, last, head, plain, 0, plain.length);
                out.write(ByteBuffer.allocate(4).putInt(plain.length | (last ? LAST : 0)).array());
                out.write(sealed);
                counter++;
            }

            @Override public void flush() throws IOException { out.flush(); }

            @Override public void close() throws IOException {
                if (closed) return;
                closed = true;
                flushChunk(true);
                out.close();
            }
        };
    }

    /** Writes the plain backup to {@code target}; refuses a wrong passphrase or a changed or cut-off file. */
    static void decrypt(Path source, Path target, char[] passphrase) {
        decrypt(source, target, new Opener(passphrase));
    }

    static void decrypt(Path source, Path target, Opener opener) {
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(source)));
             OutputStream out = Files.newOutputStream(target)) {
            byte[] head = in.readNBytes(MAGIC.length + 16 + 4 + 8);
            if (head.length < MAGIC.length + 28 || !Arrays.equals(Arrays.copyOf(head, MAGIC.length), MAGIC))
                throw new BaobabValidationException(source + " is not an encrypted Baobab backup.");
            ByteBuffer header = ByteBuffer.wrap(head, MAGIC.length, 28);
            byte[] salt = new byte[16], prefix = new byte[8];
            header.get(salt);
            int iterations = header.getInt();
            header.get(prefix);
            if (iterations < 100_000 || iterations > 10_000_000) throw new BaobabValidationException(source + " is not an encrypted Baobab backup.");
            SecretKeySpec key = opener.key(salt, iterations);
            for (int counter = 0; ; counter++) {
                int marked;
                try {
                    marked = in.readInt();
                } catch (EOFException cut) {
                    throw new BaobabValidationException(source + " is cut off: its last part is missing.");
                }
                boolean last = (marked & LAST) != 0;
                int length = marked & ~LAST;
                if (length > CHUNK) throw new BaobabValidationException(source + " is damaged.");
                byte[] sealed = in.readNBytes(length + 16);
                if (sealed.length != length + 16) throw new BaobabValidationException(source + " is cut off: its last part is missing.");
                try {
                    out.write(crypt(Cipher.DECRYPT_MODE, key, prefix, counter, last, head, sealed, 0, sealed.length));
                } catch (IOException wrong) {
                    throw new BaobabValidationException(counter == 0 ? "The passphrase is not right for " + source.getFileName() + "."
                            : source + " was changed after it was made.");
                }
                if (last) {
                    if (in.read() != -1) throw new BaobabValidationException(source + " has data after its end.");
                    return;
                }
            }
        } catch (IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
    }

    private static byte[] crypt(int mode, SecretKeySpec key, byte[] prefix, int counter, boolean last, byte[] head,
                                byte[] data, int offset, int length) throws IOException {
        try {
            byte[] nonce = ByteBuffer.allocate(12).put(prefix).putInt(counter).array();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(head);
            cipher.updateAAD(ByteBuffer.allocate(5).putInt(counter).put((byte) (last ? 1 : 0)).array());
            return cipher.doFinal(data, offset, length);
        } catch (AEADBadTagException wrong) {
            throw new IOException("wrong key or changed data", wrong);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Backup encryption failed", failure);
        }
    }

    private static SecretKeySpec derive(char[] passphrase, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(passphrase, salt, iterations, 256);
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return new SecretKeySpec(key, "AES");
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Backup key derivation failed", failure);
        }
    }

    private static char[] checked(char[] passphrase) {
        if (passphrase.length < MIN_LENGTH) {
            throw new BaobabValidationException("A backup passphrase needs at least " + MIN_LENGTH + " characters.");
        }
        return passphrase;
    }

    private static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
