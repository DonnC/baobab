package com.baobab.organization.service;

import com.baobab.organization.document.OrganizationUnit;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for OrganizationUnit.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class OrganizationUnitService extends DocumentService<OrganizationUnit> {

    public OrganizationUnitService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, OrganizationUnit.class);
    }
}
