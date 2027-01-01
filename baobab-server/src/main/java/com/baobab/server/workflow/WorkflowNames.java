package com.baobab.server.workflow;

import com.baobab.core.Baobab;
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
        return describe(leaf, null);
    }

    /**
     * As {@link #describe(Gate.Leaf)} for one document type: rules name their choices for it ("Manager of the Receiving
     * Branch") and fields read by their labels.
     */
    String describe(Gate.Leaf leaf, String documentType) {
        String text = leaf.describe(this::userName, value -> ruleLabel(value, documentType));
        if (documentType == null || (leaf.pool() != Gate.Pool.FIELD && leaf.pool() != Gate.Pool.MANAGER) || "maker".equals(leaf.value())) return text;
        String label = fieldLabel(documentType, leaf.value());
        return label == null ? text : text.replace("the " + leaf.value().replace('_', ' '), "the " + label);
    }

    /** A field's label on a document type, or null when it has none or isn't known. */
    private static String fieldLabel(String documentType, String fieldname) {
        return Baobab.meta().find(documentType).flatMap(definition -> definition.fields().stream()
                .filter(field -> fieldname.equals(field.fieldname()) && field.label() != null && !field.label().isBlank())
                .map(field -> field.label().trim()).findFirst()).orElse(null);
    }

    /** An approver rule as a person reads it: the variant's label when it offers one, else the rule's label and the value. */
    String ruleLabel(String value) {
        return ruleLabel(value, null);
    }

    /** As {@link #ruleLabel(String)}, asking the rule for its choices on this document type. */
    String ruleLabel(String value, String documentType) {
        Optional<WorkflowApprovers> rule = catalog.approvers(value);
        if (rule.isEmpty()) return value;
        int colon = value.indexOf(':');
        if (colon < 0) return rule.get().label();
        String variant = value.substring(colon + 1);
        List<WorkflowApprovers.Variant> variants;
        try {
            variants = rule.get().variants(documentType);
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
