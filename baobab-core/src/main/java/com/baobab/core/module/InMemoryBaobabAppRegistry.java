package com.baobab.core.module;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryBaobabAppRegistry implements BaobabAppRegistry {

    private final Map<String, BaobabAppManifest> manifests = new ConcurrentHashMap<>();

    @Override
    public void register(BaobabAppManifest manifest) {
        manifests.put(manifest.appId(), manifest);
    }

    @Override
    public Collection<BaobabAppManifest> listAll() {
        return manifests.values();
    }

    @Override
    public Optional<BaobabAppManifest> find(String appId) {
        return Optional.ofNullable(manifests.get(appId));
    }
}

