package com.baobab.core.service;

import com.baobab.core.document.WorkflowStep;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

/** Stored WorkflowStep records. The workflow engine holds the rules; nothing else writes them. */
@Service
public class WorkflowStepService extends DocumentService<WorkflowStep> {
    public WorkflowStepService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, WorkflowStep.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }
}
