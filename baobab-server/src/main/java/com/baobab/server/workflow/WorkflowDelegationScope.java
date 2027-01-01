package com.baobab.server.workflow;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Approval delegations are personal: people see those they gave or received. People who manage workflows (write on
 * Workflow) see every one, to fix or end them.
 */
@Component
class WorkflowDelegationScope implements BaobabRecordScope {
    private final BaobabSecurityService security;

    WorkflowDelegationScope(BaobabSecurityService security) {
        this.security = security;
    }

    @Override
    public List<FilterCriterion> conditions(String documentType) {
        if (!BaobabConstants.Resources.WORKFLOW_DELEGATION.equals(documentType)
                || security.hasDocumentPermission(BaobabConstants.Resources.WORKFLOW, "write")) {
            return List.of();
        }
        BaobabSecuritySnapshot snapshot = security.currentSnapshot();
        List<String> me = snapshot == null || snapshot.principals() == null ? List.of() : List.copyOf(snapshot.principals());
        if (me.isEmpty()) return List.of(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.EQ, null));
        return List.of(FilterCriterion.anyOf(
                List.of(new FilterCriterion("delegator", SqlFilterOperator.IN, me)),
                List.of(new FilterCriterion("delegate", SqlFilterOperator.IN, me))));
    }
}
