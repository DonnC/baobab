package com.baobab.server.files;

import com.baobab.core.document.GenericDocument;

public record BaobabFileDescriptor(
        GenericDocument document,
        String storageProvider,
        String storagePath,
        String contentType,
        boolean privateFile) {
}
