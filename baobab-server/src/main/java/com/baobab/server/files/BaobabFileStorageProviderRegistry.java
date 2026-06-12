package com.baobab.server.files;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.utils.BaobabConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class BaobabFileStorageProviderRegistry {

    private final Map<String, BaobabFileStorageProvider> providers;

    public BaobabFileStorageProviderRegistry(List<BaobabFileStorageProvider> providers) {
        this.providers = new LinkedHashMap<>();
        providers.forEach(provider -> this.providers.put(provider.key(), provider));
    }

    public BaobabFileStorageProvider get(String key) {
        String resolvedKey = key == null || key.isBlank()
                ? BaobabConstants.FileStorage.DEFAULT_PROVIDER
                : key.trim();
        BaobabFileStorageProvider provider = providers.get(resolvedKey);
        if (provider == null) {
            throw new BaobabConfigurationException("File storage provider is not registered: " + resolvedKey);
        }
        return provider;
    }
}
