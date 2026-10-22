package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

/**
 * Default generic implementation of DocumentService for resources without a
 * specialized service.
 */
@Service
public class GenericDocumentService extends DocumentService<BaobabDocument> {

    public GenericDocumentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, BaobabDocument.class);
    }
}
