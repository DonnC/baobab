package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;

/**
 * Compatibility shim for any code that still refers to the old
 * BaseResourceService name.
 * This class is intentionally minimal — all logic lives in DocumentService<T>.
 *
 * @deprecated Use {@link DocumentService} directly or a concrete subclass. This
 *             will be removed in a future version.
 */
@Deprecated(forRemoval = true)
public class BaseResourceService extends DocumentService<BaobabDocument> {

    public BaseResourceService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, BaobabDocument.class);
    }
}
