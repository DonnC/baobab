package com.baobab.core.context;

import java.util.ArrayList;
import java.util.List;
import lombok.Builder;
import lombok.Data;

/**
 * Thread-local context for the Baobab application.
 * Manages user, tenant, and request-specific data.
 */
public class BaobabLocal {

    public static Context get() {
        Context ctx = BaobabExecution.current().user();
        if (ctx == null) {
            // Default "system" context if none provided
            return Context.builder()
                    .userEmail("system@baobab.internal")
                    .userName("System")
                    .tenantId("default")
                    .build();
        }
        return ctx;
    }

    @Data
    @Builder
    public static class Context {
        private String userEmail;
        private String userName;
        private String tenantId;
        @Builder.Default
        private List<String> roles = new ArrayList<>();
    }
}
