package com.baobab.server.ai;

import com.baobab.core.context.BaobabExecution;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * The signed-in user's request context, captured on the request thread and used on the assistant's worker thread, so
 * tools run with exactly the user's workspace, roles, permissions and audit identity.
 */
record AiRequestContext(BaobabExecution execution, SecurityContext security) {

    static AiRequestContext capture() {
        SecurityContext copy = SecurityContextHolder.createEmptyContext();
        copy.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        return new AiRequestContext(BaobabExecution.capture(), copy);
    }

    void run(Runnable work) {
        SecurityContextHolder.setContext(security);
        try {
            execution.run(work);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
