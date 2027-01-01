package com.baobab.core.service;

import com.baobab.core.document.WorkflowInstance;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

/** Stored WorkflowInstance records. The workflow engine holds the rules; nothing else writes them. */
@Service
public class WorkflowInstanceService extends DocumentService<WorkflowInstance> {
    public WorkflowInstanceService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, WorkflowInstance.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
