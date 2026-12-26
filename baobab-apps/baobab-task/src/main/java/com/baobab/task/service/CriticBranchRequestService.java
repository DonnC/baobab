package com.baobab.task.service;

import com.baobab.task.document.CriticBranchRequest;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for CriticBranchRequest.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class CriticBranchRequestService extends DocumentService<CriticBranchRequest> {

    public CriticBranchRequestService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, CriticBranchRequest.class);
    }
}
