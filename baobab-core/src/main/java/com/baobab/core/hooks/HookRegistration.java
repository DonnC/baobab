package com.baobab.core.hooks;

record HookRegistration(
        String resource,
        HookEvent event,
        HookExecutionMode executionMode,
        DocumentHook handler,
        String description,
        int order,
        long registrationSequence
) {
}
