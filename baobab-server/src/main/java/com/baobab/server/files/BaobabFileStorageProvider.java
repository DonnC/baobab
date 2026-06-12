package com.baobab.server.files;

import org.springframework.core.io.Resource;

public interface BaobabFileStorageProvider {

    String key();

    BaobabStoredFile store(BaobabFileStorageRequest request);

    Resource load(String storagePath);
}
