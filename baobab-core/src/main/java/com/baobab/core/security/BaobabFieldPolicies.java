package com.baobab.core.security;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Applies every {@link BaobabFieldPolicy} an app registers; does nothing when there are none. */
@Component
public class BaobabFieldPolicies {

    private final List<BaobabFieldPolicy> policies;

    public BaobabFieldPolicies(ObjectProvider<BaobabFieldPolicy> policies) {
        this.policies = policies.orderedStream().toList();
    }

    public Map<String, Object> beforeResponse(String documentType, Map<String, Object> document) {
        if (!policies.isEmpty() && document != null && !isSystem()) {
            policies.forEach(policy -> policy.beforeResponse(documentType, document));
        }
        return document;
    }

    public Set<String> protectedFields(String documentType) {
        if (policies.isEmpty() || isSystem()) {
            return Set.of();
        }
        Set<String> fields = new HashSet<>();
        policies.forEach(policy -> fields.addAll(policy.protectedFields(documentType)));
        return fields;
    }

    public Set<String> hiddenFields(String documentType) {
        if (policies.isEmpty() || isSystem()) {
            return Set.of();
        }
        Set<String> fields = new HashSet<>();
        policies.forEach(policy -> fields.addAll(policy.hiddenFields(documentType)));
        return fields;
    }

    private static boolean isSystem() {
        return TenantContext.current().map(TenantExecution::systemMode).orElse(false);
    }

    /** Value-dependent policies need the complete record before selected fields can be returned. */
    public boolean requiresFullRecord() { return !policies.isEmpty() && !isSystem(); }
}
