package com.baobab.organization.service;

import com.baobab.organization.document.Assignment;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for Assignment.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class AssignmentService extends DocumentService<Assignment> {

    public AssignmentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Assignment.class);
    }
}
