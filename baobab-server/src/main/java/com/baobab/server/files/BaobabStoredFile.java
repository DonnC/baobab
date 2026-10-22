package com.baobab.server.files;

public record BaobabStoredFile(
        String providerKey,
        String storagePath,
        String fileName,
        String contentType,
        long size,
        boolean privateFile) {
}
