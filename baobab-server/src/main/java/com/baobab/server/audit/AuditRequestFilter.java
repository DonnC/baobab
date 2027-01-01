package com.baobab.server.audit;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.context.BaobabExecution;
import com.baobab.core.audit.*;
import com.baobab.core.security.*;
import com.baobab.core.utils.BaobabConstants;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import java.io.IOException;
import java.util.List;

/** Metadata-only envelopes. A separate transaction preserves rejected/rolled-back request outcomes. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@Slf4j
public class AuditRequestFilter extends OncePerRequestFilter {
    /** Reserved partition: unauthenticated claims are never attributed to a tenant membership. */
    public static final String INSTALLATION_SCOPE = AuditFields.INSTALLATION_SCOPE;
    private final AuditRequestWriter writer;
    @Value("${baobab.audit.capture-reads:false}")
    private boolean captureReads;
    private final List<AuditCapturePolicy> policies;
    public AuditRequestFilter(AuditRequestWriter writer,List<AuditCapturePolicy> policies) {
        this.writer=writer;this.policies=policies;
    }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        String path=request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/") || policies.stream().anyMatch(policy->!policy.captureRequest(request.getMethod(),path));
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        var context=AuditExecutionContext.create(request.getHeader(BaobabConstants.HEADER_REQUEST_ID),request.getMethod(),null,
                request.getRemoteAddr(),request.getHeader("User-Agent"));
        within(BaobabExecution.current().withAudit(context),request,response,(req,res)->recorded(context,request,response,chain));
    }

    /** Runs the rest of the request in {@code execution}. */
    public static void within(BaobabExecution execution,HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        try {
            execution.<Void,Exception>call(()->{chain.doFilter(request,response);return null;});
        } catch(ServletException|IOException|RuntimeException failure) {
            throw failure;
        } catch(Exception failure) {
            throw new ServletException(failure);
        }
    }

    private static Map<String,Object> details(AuditExecutionContext.State context) {
        var details=new LinkedHashMap<String,Object>(context.details);
        if(context.issue!=null) details.put(BaobabTraces.ISSUE_DETAIL,context.issue);
        return details.isEmpty()?null:details;
    }

    private void recorded(AuditExecutionContext.State context,HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        response.setHeader(BaobabConstants.HEADER_AUDIT_ID,context.requestId);
        response.setHeader(BaobabConstants.HEADER_REQUEST_ID,context.externalId==null || context.externalId.isBlank()?context.requestId:context.externalId);
        boolean failed=true;
        try { chain.doFilter(request,response); failed=false; }
        finally {
            int status=failed?500:response.getStatus();
            var outcome=context.outcome!=null?context.outcome:status==401||status==403||status==429?AuditOutcome.DENIED:status>=400?AuditOutcome.FAILED:AuditOutcome.COMPLETED;
            String pattern=String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
            // A route pattern avoids persisting arbitrary values embedded in app URL segments.
            if("null".equals(pattern)) pattern="/api/**";
            String finalPattern=pattern;
            boolean successfulRead = status < 400 && Set.of("GET","HEAD","OPTIONS").contains(request.getMethod());
            // Routine reads (including ledger browsing and progress polls) do not produce envelopes.
            // Explicit semantic reads, authentication and failures remain visible.
            if (!successfulRead || captureReads || context.action != null) {
                writer.submit(AuditExecutionContext.snapshot(),AuditEventRequest.builder()
                        .action(context.action==null?AuditFields.HTTP_REQUEST:context.action)
                        .category(context.category==null?AuditCategory.REQUEST:context.category).outcome(outcome)
                        .occurredAt(Instant.now()).httpStatus(status).requestPath(finalPattern)
                        .reasonCode(status<400?null:context.errorCode!=null?context.errorCode:BaobabErrors.ofStatus(status).code())
                        .details(details(context)).source("http").build());
            }
        }
    }
}
