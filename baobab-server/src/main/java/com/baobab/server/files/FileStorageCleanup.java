package com.baobab.server.files;

import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.files.BaobabFileStorageProvider;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.FileService;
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

    FileStorageCleanup(HookManager hooks, BaobabFileStorageProviderRegistry stores, BaobabCaches caches,
                       BaobabSecurityService security) {
        this.stores = stores;
        var descriptors = caches.workspace(BaobabConstants.CacheRegions.FILES);
        // Making a file public is its own right on every route that saves a File, not only on upload: an edit or a
        // create through the document API must not put a private attachment on the internet.
        hooks.registerSystemHook(HookEvent.BEFORE_SAVE, (document, context) -> {
            if (!BaobabConstants.Resources.FILE.equals(context.documentType()) || !(document instanceof BaobabDocument file)) return;
            if (!Boolean.FALSE.equals(publicFlag(file.fieldValue(BaobabConstants.FileFields.IS_PRIVATE)))) return;
            BaobabDocument old = context.oldDoc(BaobabDocument.class);
            boolean wasPublic = old != null && Boolean.FALSE.equals(publicFlag(old.fieldValue(BaobabConstants.FileFields.IS_PRIVATE)));
            if (!wasPublic && !security.hasDocumentPermission(BaobabConstants.Resources.FILE, FileService.PUBLISH)) {
                throw new BaobabPermissionDeniedException(
                        "Not permitted to publish files. Keep it private, or ask for the File publish right.");
            }
        });
        // A changed file (made private, moved) is seen by readers at once, not when its cached description expires.
        hooks.registerSystemHook(HookEvent.AFTER_SAVE, (document, context) -> {
            if (BaobabConstants.Resources.FILE.equals(context.documentType()) && document instanceof BaobabDocument file && file.getId() != null) {
                descriptors.evict(file.getId().toString());
            }
        });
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

    /** is_private as stored: a Boolean, or 0/1 and "true"/"false" from other routes. */
    private static Boolean publicFlag(Object value) {
        if (value == null) return null;
        if (value instanceof Boolean flag) return flag;
        String text = value.toString().trim();
        if (text.equals("0") || text.equalsIgnoreCase("false")) return Boolean.FALSE;
        if (text.equals("1") || text.equalsIgnoreCase("true")) return Boolean.TRUE;
        return null;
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
