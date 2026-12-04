package com.baobab.core.automation;

/** App-owned resources, usable with or without a Baobab host. */
public interface AutomationResourceProvider {
    String key();
    Object acquire() throws Exception;
    default Object acquire(AutomationStepContext context) throws Exception { return acquire(); }
    void ensureValid(Object resource) throws Exception;
    void release(Object resource) throws Exception;
}
