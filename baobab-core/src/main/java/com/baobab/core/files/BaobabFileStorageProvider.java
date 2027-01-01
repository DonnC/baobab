package com.baobab.core.files;

import org.springframework.core.io.InputStreamSource;
import org.springframework.core.io.Resource;

/**
 * Where uploaded files are kept. Baobab ships {@code filesystem}; an app adds another, such as an S3 or MinIO bucket,
 * by declaring a Spring bean of this type with its own {@link #key()}. {@code baobab.files.storage-provider} chooses the
 * store new uploads go to; each file remembers its store, so files already uploaded keep loading from where they are.
 * Access checks stay with Baobab: a store only keeps bytes, and private files are never served from it directly.
 */
public interface BaobabFileStorageProvider {

    /** The name settings and file records use, such as {@code "minio"}. */
    String key();

    /** Keeps the content and says where; the path is what {@link #load} and {@link #delete} receive later. */
    StoredFile store(StorageRequest request);

    /** The stored content. Throw a Baobab persistence exception when it is missing. */
    Resource load(String storagePath);

    /** Removes the stored content once its file record is deleted and committed; nothing to do if it is already gone. */
    void delete(String storagePath);

    /**
     * A file to keep: its id, workspace, cleaned file name, type, whether it is private, the folder asked for, its size
     * and its content, which may be read once.
     */
    record StorageRequest(String fileId, String tenantId, String fileName, String contentType, boolean privateFile,
            String folderPath, long size, InputStreamSource content) {
    }

    /** What was stored: the store's key, the path within it, and the file's name, type, size and privacy. */
    record StoredFile(String providerKey, String storagePath, String fileName, String contentType, long size, boolean privateFile) {
    }
}
