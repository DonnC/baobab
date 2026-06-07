package com.baobab.core.job;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.service.DocumentService;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

@Service
public class BackgroundJobService extends DocumentService<GenericDocument> {

    public BackgroundJobService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, GenericDocument.class);
    }
}
