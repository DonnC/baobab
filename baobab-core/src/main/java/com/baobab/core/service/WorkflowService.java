package com.baobab.core.service;

import com.baobab.core.document.Workflow;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

/** Stored Workflow records. The workflow engine holds the rules; nothing else writes them. */
@Service
public class WorkflowService extends DocumentService<Workflow> {
    public WorkflowService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, Workflow.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
