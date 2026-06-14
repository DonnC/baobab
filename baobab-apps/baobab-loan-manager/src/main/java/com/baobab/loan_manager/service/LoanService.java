package com.baobab.loan_manager.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.loan_manager.document.Loan;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Developer-owned service extension for Loan.
 * Add custom business logic, validation, and hooks here.
 */
@Slf4j
@Service
public class LoanService extends DocumentService<Loan> {

    public LoanService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Loan.class);
    }

    // Add your custom methods here
}
