package com.baobab.core.utils;

import com.baobab.core.security.TenantExecution;
import org.slf4j.MDC;
import java.util.Map;

/** Bounds diagnostic context to one restored background execution, including on reused pool threads. */
public final class BaobabMdcScope implements AutoCloseable {
    private final Map<String, String> previous = MDC.getCopyOfContextMap();
    private BaobabMdcScope(Map<String, String> values) { MDC.setContextMap(values); }
    public static BaobabMdcScope execution(TenantExecution execution, String correlation) {
        return new BaobabMdcScope(Map.of(BaobabConstants.Logging.MDC_TENANT, execution.tenantId(),
            BaobabConstants.Logging.MDC_ACTOR, execution.userId() == null ? BaobabConstants.DEFAULT_ACTOR : execution.userId(),
            BaobabConstants.Logging.MDC_REQUEST_ID, correlation));
    }
    @Override public void close() { if (previous == null) MDC.clear(); else MDC.setContextMap(previous); }
}
