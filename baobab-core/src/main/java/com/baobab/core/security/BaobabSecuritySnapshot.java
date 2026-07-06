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
        @JsonProperty("documents") Map<String, BaobabDocumentPermission> documents) {

    public boolean canAccessModule(String moduleId) {
        if (systemMode) {
            return true;
        }
        BaobabModulePermission permission = modules.get(moduleId);
        return permission != null && permission.access();
    }

    public boolean canDesignModule(String moduleId) {
        if (systemMode) {
            return true;
        }
        BaobabModulePermission permission = modules.get(moduleId);
        return permission != null && permission.design();
    }

    public boolean canAccessDocument(String documentType, String action) {
        if (systemMode) {
            return true;
        }
        BaobabDocumentPermission permission = documents.get(documentType);
        return permission != null && permission.allows(action);
    }

    public Set<String> visibleDocuments() {
        return documents.entrySet().stream()
                .filter(entry -> entry.getValue() != null && entry.getValue().access())
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    public List<String> roles() {
        return currentUser == null ? List.of() : currentUser.roles();
    }
}
