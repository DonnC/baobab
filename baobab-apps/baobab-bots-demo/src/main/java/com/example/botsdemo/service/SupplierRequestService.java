package com.example.botsdemo.service;

import com.example.botsdemo.document.SupplierRequest;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for SupplierRequest.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class SupplierRequestService extends DocumentService<SupplierRequest> {

    public SupplierRequestService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, SupplierRequest.class);
    }
}
