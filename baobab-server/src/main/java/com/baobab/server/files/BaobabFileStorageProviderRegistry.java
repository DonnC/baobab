package com.baobab.server.files;

import com.baobab.core.files.BaobabFileStorageProvider;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.utils.BaobabConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class BaobabFileStorageProviderRegistry {

    private final Map<String, BaobabFileStorageProvider> providers;

    private final String defaultProvider;

    public BaobabFileStorageProviderRegistry(List<BaobabFileStorageProvider> providers) {
        this(providers, BaobabConstants.FileStorage.DEFAULT_PROVIDER);
    }

    /** {@code defaultProvider} receives uploads that name no store ({@code baobab.files.storage-provider}). */
    public BaobabFileStorageProviderRegistry(List<BaobabFileStorageProvider> providers, String defaultProvider) {
        this.defaultProvider = defaultProvider == null || defaultProvider.isBlank() ? BaobabConstants.FileStorage.DEFAULT_PROVIDER : defaultProvider.trim();
        this.providers = new LinkedHashMap<>();
        providers.forEach(provider -> this.providers.put(provider.key(), provider));
    }

    public BaobabFileStorageProvider get(String key) {
        String resolvedKey = key == null || key.isBlank() ? defaultProvider : key.trim();
        BaobabFileStorageProvider provider = providers.get(resolvedKey);
        if (provider == null) {
            throw new BaobabConfigurationException("File storage provider is not registered: " + resolvedKey);
        }
        return provider;
    }
}
