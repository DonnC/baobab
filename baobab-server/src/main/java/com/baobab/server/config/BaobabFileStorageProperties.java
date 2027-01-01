package com.baobab.server.config;

import com.baobab.core.utils.BaobabConstants;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "baobab.files")
public class BaobabFileStorageProperties {

    private String rootPath = ".baobab/files";
    private String publicBaseUrl = "";
    /** The store new uploads go to, by its key; {@code filesystem} unless an app adds another. */
    private String storageProvider = BaobabConstants.FileStorage.DEFAULT_PROVIDER;

    public String getStorageProvider() {
        return storageProvider;
    }

    public void setStorageProvider(String storageProvider) {
        this.storageProvider = storageProvider;
    }

    public String getRootPath() {
        return rootPath;
    }

    public void setRootPath(String rootPath) {
        this.rootPath = rootPath;
    }

    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    public void setPublicBaseUrl(String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl;
    }
}
