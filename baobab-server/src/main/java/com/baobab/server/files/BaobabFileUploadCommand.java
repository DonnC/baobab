package com.baobab.server.files;

public record BaobabFileUploadCommand(
        String documentType,
        String documentId,
        String attachmentDraftId,
        boolean privateFile,
        String folderPath,
        String storageProvider) {
}
