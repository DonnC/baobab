package com.baobab.core.automation;

import java.util.Set;

/** A trusted app/configuration grants an authenticated principal specific implementations in one tenant. */
public record AutomationWorkerGrant(String tenant, String principal, Set<String> implementations, String runtime) {
    public AutomationWorkerGrant(String tenant, String principal, Set<String> implementations) {
        this(tenant, principal, implementations, "external");
    }
    public AutomationWorkerGrant {
        implementations = Set.copyOf(implementations);
        if (!Set.of("python", "java", "external").contains(runtime)) throw new IllegalArgumentException("Invalid external runtime");
    }
}
