package com.baobab.server.files;

import java.util.Map;

public record BaobabStoredMediaResponse(
        String name,
        String url,
        Long size,
        String type,
        String fileId,
        Map<String, Object> metadata,
        String downloadUrl) {
}
