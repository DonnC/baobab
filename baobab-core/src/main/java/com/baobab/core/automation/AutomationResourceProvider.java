package com.baobab.core.automation;

/** App-owned resources; no browser or automation dependency in the engine. */
public interface AutomationResourceProvider {
    String key();
    Object acquire() throws Exception;
    void ensureValid(Object resource) throws Exception;
    void release(Object resource) throws Exception;
}
