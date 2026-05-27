package com.baobab.core.module;

import java.util.Collection;
import java.util.Optional;

public interface BaobabAppRegistry {

    void register(BaobabAppManifest manifest);

    Collection<BaobabAppManifest> listAll();

    Optional<BaobabAppManifest> find(String appId);
}

