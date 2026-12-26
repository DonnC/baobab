package com.baobab.task.service;

import com.baobab.task.document.SupplierPayment;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for SupplierPayment.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class SupplierPaymentService extends DocumentService<SupplierPayment> {

    public SupplierPaymentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, SupplierPayment.class);
    }
}
