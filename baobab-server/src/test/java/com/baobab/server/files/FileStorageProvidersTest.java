package com.baobab.server.files;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.files.BaobabFileStorageProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The shipped store keeps, loads and deletes content; the registry sends uploads to the configured store. */
class FileStorageProvidersTest {

    @Test
    void theFilesystemStoreKeepsLoadsAndDeletes(@TempDir Path root) throws Exception {
        FilesystemBaobabFileStorageProvider store = new FilesystemBaobabFileStorageProvider(root);
        byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);
        BaobabFileStorageProvider.StoredFile stored = store.store(new BaobabFileStorageProvider.StorageRequest(
                "id-1", "default", "note.txt", "text/plain", true, "", bytes.length, new ByteArrayResource(bytes)));
        assertThat(stored.size()).isEqualTo(5);
        assertThat(store.load(stored.storagePath()).getContentAsByteArray()).isEqualTo(bytes);
        store.delete(stored.storagePath());
        assertThat(Files.exists(root.resolve(stored.storagePath()))).isFalse();
        store.delete(stored.storagePath());
        assertThatThrownBy(() -> store.delete("../outside.txt")).isInstanceOf(RuntimeException.class);
    }

    @Test
    void uploadsThatNameNoStoreGoToTheConfiguredOne() {
        BaobabFileStorageProvider bucket = new BaobabFileStorageProvider() {
            @Override public String key() { return "bucket"; }
            @Override public StoredFile store(StorageRequest request) { return null; }
            @Override public Resource load(String storagePath) { return null; }
            @Override public void delete(String storagePath) { }
        };
        BaobabFileStorageProviderRegistry registry = new BaobabFileStorageProviderRegistry(List.of(bucket), "bucket");
        assertThat(registry.get(null)).isSameAs(bucket);
        assertThat(registry.get("bucket")).isSameAs(bucket);
        assertThatThrownBy(() -> registry.get("filesystem")).isInstanceOf(BaobabConfigurationException.class);
    }
}
