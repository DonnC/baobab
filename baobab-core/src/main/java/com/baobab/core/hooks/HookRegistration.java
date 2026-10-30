package com.baobab.core.hooks;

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
    java.util.Map<String, String> metricTags() {
        return java.util.Map.of(
                "resource", resource,
                "event", event.name(),
                "mode", executionMode.name());
    }
}
