package com.baobab.loan_manager.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.hooks.HookContext;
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

    public void recordExternalProjectMilestone(String projectName, String status, HookContext context) {
        log.info(
                "Loan app received cross-app project milestone projectName={} status={} tenant={} requestId={}",
                projectName,
                status,
                context.tenantId(),
                context.requestId());
    }
}
