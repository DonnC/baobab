package com.baobab.core.service;

import com.baobab.core.document.WorkflowStepPool;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

/** Stored WorkflowStepPool records. The workflow engine holds the rules; nothing else writes them. */
@Service
public class WorkflowStepPoolService extends DocumentService<WorkflowStepPool> {
    public WorkflowStepPoolService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, WorkflowStepPool.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
