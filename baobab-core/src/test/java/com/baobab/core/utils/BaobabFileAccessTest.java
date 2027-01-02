package com.baobab.core.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs on the system the tests run on: POSIX permissions here, an access list on Windows. */
class BaobabFileAccessTest {
    @TempDir Path folder;

    @Test
    void aNewFileIsReadableByItsOwnerOnly() throws Exception {
        Path key = folder.resolve("site.key");
        BaobabFileAccess.createOwnerOnly(key);
        assertThat(key).exists();
        assertThat(BaobabFileAccess.othersCanRead(key)).isFalse();
    }

    @Test
    void anOpenFileIsNoticedAndClosed() throws Exception {
        Path settings = folder.resolve("local.properties");
        Files.writeString(settings, "x=1");
        if (settings.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(settings, PosixFilePermissions.fromString("rw-r--r--"));
            assertThat(BaobabFileAccess.othersCanRead(settings)).isTrue();
            assertThat(BaobabFileAccess.fixHint(settings)).startsWith("chmod 600");
        } else {
            assertThat(BaobabFileAccess.fixHint(settings)).startsWith("icacls");
        }
        BaobabFileAccess.ownerOnly(settings);
        assertThat(BaobabFileAccess.othersCanRead(settings)).isFalse();
        BaobabFileAccess.ownerOnly(folder);
        assertThat(BaobabFileAccess.othersCanRead(folder)).isFalse();
    }
}
