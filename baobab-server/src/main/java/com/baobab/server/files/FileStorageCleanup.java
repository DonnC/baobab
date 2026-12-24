package com.baobab.server.files;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.files.BaobabFileStorageProvider;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.utils.BaobabConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Removes a file's stored content from its store once its File record is deleted and the delete commits, so a rolled
 * back delete never loses the content. A store that fails is logged; the record is already gone.
 */
@Component
class FileStorageCleanup {
    private static final Logger log = LoggerFactory.getLogger(FileStorageCleanup.class);

    private final BaobabFileStorageProviderRegistry stores;

    FileStorageCleanup(HookManager hooks, BaobabFileStorageProviderRegistry stores, com.baobab.core.cache.BaobabCaches caches) {
        this.stores = stores;
        var descriptors = caches.workspace(BaobabConstants.CacheRegions.FILES);
        hooks.registerSystemHook(HookEvent.AFTER_DELETE, (document, context) -> {
            if (!BaobabConstants.Resources.FILE.equals(context.documentType()) || !(document instanceof BaobabDocument file)) return;
            // A deleted file is gone for readers at once, not when its cached description expires.
            if (file.getId() != null) descriptors.evict(file.getId().toString());
            Object provider = file.fieldValue(BaobabConstants.FileFields.STORAGE_PROVIDER);
            Object path = file.fieldValue(BaobabConstants.FileFields.STORAGE_PATH);
            if (path == null || path.toString().isBlank()) return;
            Runnable remove = () -> remove(provider == null ? null : provider.toString(), path.toString());
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() { remove.run(); }
                });
            } else {
                remove.run();
            }
        });
    }

    private void remove(String provider, String path) {
        try {
            BaobabFileStorageProvider store = stores.get(provider);
            store.delete(path);
        } catch (RuntimeException failure) {
            log.warn("Could not remove stored file {} from {}: {}", path, provider, failure.getMessage());
        }
    }
}
