package com.baobab.core.automation;

import java.util.Map;

/** Broker/DB/REST adapters agree a business key. Source acknowledgement happens only after durable acceptance. */
public final class AutomationIngress {
    private final AutomationEngine engine;
    public AutomationIngress(AutomationEngine engine) { this.engine = engine; }
    public AutomationRun accept(AutomationDefinition workflow, String businessKey, Map<String, Object> input, Runnable acknowledge) {
        var receipt = engine.submit(workflow, businessKey, input);
        acknowledge.run();
        return receipt;
    }
}
