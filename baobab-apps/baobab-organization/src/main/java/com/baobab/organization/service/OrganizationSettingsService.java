package com.baobab.organization.service;

import com.baobab.organization.document.OrganizationSettings;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for OrganizationSettings.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class OrganizationSettingsService extends DocumentService<OrganizationSettings> {

    public OrganizationSettingsService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, OrganizationSettings.class);
    }
}
