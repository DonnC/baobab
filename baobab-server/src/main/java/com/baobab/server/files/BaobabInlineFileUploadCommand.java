package com.baobab.server.files;

public record BaobabInlineFileUploadCommand(
        String documentType,
        String documentId,
        String attachmentDraftId,
        boolean privateFile,
        String folderPath,
        String storageProvider,
        String fileName,
        String contentType,
        byte[] content) {
}
