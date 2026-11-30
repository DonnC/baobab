package com.baobab.core.automation;

/** Register as an ordinary app Spring bean. IDs include a version, e.g. customer.lookup@1. */
public interface AutomationStep {
    String implementation();
    StepResult execute(AutomationStepContext context) throws Exception;
}
