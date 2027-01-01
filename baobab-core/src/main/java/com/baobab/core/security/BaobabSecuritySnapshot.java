package com.baobab.core.security;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public record BaobabSecuritySnapshot(
        @JsonProperty("tenant_id") String tenantId,
        @JsonProperty("system_mode") boolean systemMode,
        @JsonProperty("current_user") BaobabCurrentUser currentUser,
        @JsonProperty("modules") Map<String, BaobabModulePermission> modules,
        @JsonProperty("documents") Map<String, BaobabDocumentPermission> documents,
        /** Ids of the user and of each role they hold, as records are shared with: stable when an email or name is reused. */
        @JsonProperty("principals") Set<String> principals) {

    public BaobabSecuritySnapshot {
        principals = principals == null ? Set.of() : Set.copyOf(principals);
    }

    public BaobabSecuritySnapshot(String tenantId, boolean systemMode, BaobabCurrentUser currentUser,
            Map<String, BaobabModulePermission> modules, Map<String, BaobabDocumentPermission> documents) {
        this(tenantId, systemMode, currentUser, modules, documents, Set.of());
    }

    public boolean canAccessModule(String moduleId) {
        if (com.baobab.core.module.AppsTurnedOff.app(moduleId)) return false; // an app turned off is closed to everyone
        if (systemMode) {
            return true;
        }
        BaobabModulePermission permission = modules.get(moduleId);
        return permission != null && permission.access();
    }

    public boolean canDesignModule(String moduleId) {
        if (com.baobab.core.module.AppsTurnedOff.app(moduleId)) return false;
        if (systemMode) {
            return true;
        }
        BaobabModulePermission permission = modules.get(moduleId);
        return permission != null && permission.design();
    }

    public boolean canAccessDocument(String documentType, String action) {
        if (com.baobab.core.module.AppsTurnedOff.document(documentType)) return false;
        if (systemMode) {
            return true;
        }
        BaobabDocumentPermission permission = documents.get(documentType);
        return permission != null && permission.allows(action);
    }

    public Set<String> visibleDocuments() {
        return documents.entrySet().stream()
                .filter(entry -> entry.getValue() != null && entry.getValue().access())
                .filter(entry -> !com.baobab.core.module.AppsTurnedOff.document(entry.getKey()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** This snapshot with only {@code types} left open: what a Connected App limited to those documents may reach. */
    public BaobabSecuritySnapshot limitedTo(Set<String> types) {
        Map<String, BaobabDocumentPermission> kept = new java.util.LinkedHashMap<>();
        documents.forEach((type, permission) -> { if (types.contains(type)) kept.put(type, permission); });
        // An administrator's snapshot opens everything at once; limited, it holds only these types' rights.
        return new BaobabSecuritySnapshot(tenantId, false, currentUser, modules, Map.copyOf(kept), principals);
    }

    public List<String> roles() {
        return currentUser == null ? List.of() : currentUser.roles();
    }
}
