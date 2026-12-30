package com.baobab.core.backup;

import com.baobab.core.exception.BaobabValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BackupCipherTest {
    @TempDir Path folder;
    private final char[] passphrase = "correct horse battery".toCharArray();

    @Test
    void aBackupOpensOnlyWithItsPassphraseAndUnchanged() throws Exception {
        byte[] plain = new byte[(1 << 20) * 2 + 12345];   // more than two chunks
        new Random(7).nextBytes(plain);
        Path sealed = folder.resolve("b.zip.enc");
        try (OutputStream out = BackupCipher.encrypting(Files.newOutputStream(sealed), passphrase)) { out.write(plain); }
        assertThat(BackupCipher.isEncrypted(sealed)).isTrue();
        assertThat(Files.size(sealed)).isGreaterThan(plain.length);

        Path opened = folder.resolve("b.zip");
        BackupCipher.decrypt(sealed, opened, passphrase);
        assertThat(Files.readAllBytes(opened)).isEqualTo(plain);

        assertThatThrownBy(() -> BackupCipher.decrypt(sealed, folder.resolve("x"), "wrong passphrase!".toCharArray()))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("passphrase is not right");

        byte[] bytes = Files.readAllBytes(sealed);
        byte[] changed = bytes.clone();
        changed[changed.length - 100] ^= 1;
        Path tampered = Files.write(folder.resolve("t.zip.enc"), changed);
        assertThatThrownBy(() -> BackupCipher.decrypt(tampered, folder.resolve("y"), passphrase)).hasMessageContaining("changed");

        Path cut = Files.write(folder.resolve("c.zip.enc"), Arrays.copyOf(bytes, (1 << 20) + 100));
        assertThatThrownBy(() -> BackupCipher.decrypt(cut, folder.resolve("z"), passphrase)).hasMessageContaining("cut off");
    }

    @Test
    void anEmptyBackupStillHasItsClosingPart() throws Exception {
        Path sealed = folder.resolve("e.zip.enc");
        BackupCipher.encrypting(Files.newOutputStream(sealed), passphrase).close();
        Path opened = folder.resolve("e.zip");
        BackupCipher.decrypt(sealed, opened, passphrase);
        assertThat(Files.size(opened)).isZero();
        assertThat(BackupCipher.isEncrypted(folder.resolve("missing"))).isFalse();
    }
}
