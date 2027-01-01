package com.baobab.organization.service;

import com.baobab.organization.document.Responsibility;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for Responsibility.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class ResponsibilityService extends DocumentService<Responsibility> {

    public ResponsibilityService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Responsibility.class);
    }
}
