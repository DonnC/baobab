package com.baobab.core.security;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import java.util.LinkedHashMap;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.HashMap;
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
            if (BaobabConstants.Resources.VERSION.equals(documentType)) protectHistory(document);
        }
        return document;
    }

    /** A Version shows another document's values, so that document's policies decide which changes it may show. */
    private void protectHistory(Map<String, Object> version) {
        Object changes = version.get(BaobabConstants.VersionFields.CHANGES);
        if (changes == null) return;
        Object source = version.get(BaobabConstants.VersionFields.REFERENCE_TYPE);
        Map<String, Object> visible = Map.of();
        try {
            boolean readable = !(changes instanceof String text) || text.stripLeading().startsWith("{");
            if (source != null && readable) visible = historicalChanges(source.toString(), changes);
        } catch (RuntimeException unreadable) {
            // Changes that cannot be read cannot be checked, so none are shown.
        }
        version.put(BaobabConstants.VersionFields.CHANGES, changes instanceof String ? BaobabJsonUtils.toJson(visible) : visible);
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

    /** Values a policy would hide or mask show up changed when this passes through it. */
    private static final String PROBE = "\u0000baobab-field-probe";
    private static final List<String> SYSTEM_FIELDS = List.of(
            "name", "owner", "created_by", "modified_by", "created_at", "modified_at", "docstatus");

    /**
     * Fields a policy hides or masks for the current user. Filtering, sorting, searching or counting by them would
     * reveal their values a guess at a time, so lists and an app's own queries leave them out.
     */
    public Set<String> unreadableFields(BResourceDefinition definition) {
        Map<String, Object> probe = new HashMap<>();
        definition.fields().forEach(field -> probe.put(field.fieldname(), PROBE));
        SYSTEM_FIELDS.forEach(fieldname -> probe.put(fieldname, PROBE));
        Map<String, Object> seen = new HashMap<>(probe);
        try {
            beforeResponse(definition.resourceName(), seen);
        } catch (RuntimeException policyNeedsRealValues) {
            // A policy that cannot handle the probe still has its declared hidden fields below.
        }
        Set<String> hidden = new HashSet<>(hiddenFields(definition.resourceName()));
        probe.forEach((fieldname, value) -> {
            if (!PROBE.equals(seen.get(fieldname))) {
                hidden.add(fieldname);
            }
        });
        return hidden;
    }

    private static boolean isSystem() {
        return TenantContext.current().map(TenantExecution::systemMode).orElse(false);
    }

    /** Value-dependent policies need the complete record before selected fields can be returned. */
    public boolean requiresFullRecord() { return !isSystem() && policies.stream().anyMatch(BaobabFieldPolicy::requiresFullRecord); }

    /** Static policies can safely remove named historical fields. Unknown/value-dependent policies withhold values. */
    public Map<String,Object> historicalChanges(String documentType, Object changes) {
        if (requiresFullRecord()) return Map.of();
        Object parsed = changes instanceof String text ? BaobabJsonUtils.toMap(text) : changes;
        if (!(parsed instanceof Map<?,?> values)) return Map.of();
        Map<String,Object> safe = new LinkedHashMap<>();
        Set<String> hidden = hiddenFields(documentType);
        values.forEach((key,value) -> { if (!hidden.contains(String.valueOf(key))) safe.put(String.valueOf(key),value); });
        return safe;
    }
}
