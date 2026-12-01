package com.baobab.core.automation;

/** Runtime-independent operation; native apps may register it as a Spring bean. */
public interface AutomationStep {
    String implementation();
    StepResult execute(AutomationStepContext context) throws Exception;
}
