package com.baobab.core.service;

import com.baobab.core.document.WorkflowDelegation;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

/** Workflow Delegation records. */
@Service
public class WorkflowDelegationService extends DocumentService<WorkflowDelegation> {
    public WorkflowDelegationService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, WorkflowDelegation.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
