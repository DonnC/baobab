package com.baobab.server.files;

import org.springframework.web.multipart.MultipartFile;

public record BaobabFileStorageRequest(
        String fileId,
        String tenantId,
        String fileName,
        String contentType,
        boolean privateFile,
        String folderPath,
        MultipartFile multipartFile) {
}
