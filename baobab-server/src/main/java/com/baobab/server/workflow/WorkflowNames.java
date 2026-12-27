package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.workflow.Gate;
import com.baobab.core.workflow.WorkflowApprovers;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Who a step waits for, in words people know: a user's name instead of their email, an approver rule's label (or its
 * chosen variant's, "Review Committee holders") instead of its code such as {@code organization.unit-holders:Review Committee}.
 */
@Component
class WorkflowNames {
    private final WorkflowCatalog catalog;
    private final GenericDocumentService documents;

    WorkflowNames(WorkflowCatalog catalog, GenericDocumentService documents) {
        this.catalog = catalog;
        this.documents = documents;
    }

    String describe(Gate.Leaf leaf) {
        return leaf.describe(this::userName, this::ruleLabel);
    }

    /** An approver rule as a person reads it: the variant's label when it offers one, else the rule's label and the value. */
    String ruleLabel(String value) {
        Optional<WorkflowApprovers> rule = catalog.approvers(value);
        if (rule.isEmpty()) return value;
        int colon = value.indexOf(':');
        if (colon < 0) return rule.get().label();
        String variant = value.substring(colon + 1);
        List<WorkflowApprovers.Variant> variants;
        try {
            variants = rule.get().variants(null);
        } catch (RuntimeException unavailable) {
            variants = List.of();
        }
        return variants.stream().filter(option -> variant.equals(option.value())).map(WorkflowApprovers.Variant::label)
                .findFirst().orElse(rule.get().label() + ": " + variant);
    }

    /** A user's display name, or the email when they have none or aren't found. */
    String userName(String email) {
        if (email == null || email.isBlank()) return email;
        List<BaobabDocument> users = TenantContext.callAs(TenantContext.system(TenantContext.requireTenantId()),
                () -> documents.getList(BaobabConstants.Resources.USER, List.of(new FilterCriterion("email", SqlFilterOperator.EQ, email)), 1, 0));
        return users.stream().map(user -> user.fieldValue("display_name")).filter(name -> name != null && !name.toString().isBlank())
                .map(Object::toString).findFirst().orElse(email);
    }
}
