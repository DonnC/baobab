package com.baobab.server.sharing;

import com.baobab.core.document.RecordShare;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import org.springframework.stereotype.Service;

/** Stored shares. {@link RecordSharing} holds the rules; nothing else writes them. */
@Service
public class RecordShareService extends DocumentService<RecordShare> {
    public RecordShareService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, RecordShare.class);
    }

    /** Access changes the moment a share does, on every server. */
    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
