package com.baobab.core.hooks;

import java.util.Map;

record HookRegistration(
        String resource,
        HookEvent event,
        HookSource source,
        HookExecutionMode executionMode,
        DocumentHook handler,
        String description,
        int order,
        long registrationSequence
) {

    /** Tags identifying this hook on its timing and failure metrics. */
    Map<String, String> metricTags() {
        return Map.of(
                "resource", resource,
                "event", event.name(),
                "mode", executionMode.name());
    }
}
