package com.baobab.core.context;

import lombok.Builder;
import lombok.Data;

/**
 * Thread-local context for the Baobab application.
 * Manages user, tenant, and request-specific data.
 */
public class BaobabLocal {

    private static final ThreadLocal<Context> currentContext = new ThreadLocal<>();

    public static void setContext(Context context) {
        currentContext.set(context);
    }

    public static Context get() {
        Context ctx = currentContext.get();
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

    public static void clear() {
        currentContext.remove();
    }

    @Data
    @Builder
    public static class Context {
        private Long userId;
        private String userEmail;
        private String userName;
        private String branch;
        private String manager;
        private String tenantId;
        private String orgId;
        private String timezone;
        private String language;
        @lombok.Builder.Default
        private java.util.List<String> roles = new java.util.ArrayList<>();
    }
}
