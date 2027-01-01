package com.baobab.server.automation;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.rpa.AutomationManager;
import com.baobab.rpa.StartOptions;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** {@code Baobab.bots()} while bots are off: every call says so. */
@Component
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "false", matchIfMissing = true)
public class AutomationOffManager implements AutomationManager {
    private static final String OFF = "Bots are off on this server. Set baobab.automation.enabled=true to use them.";

    @Override public Map<String, Object> start(String workflow, String version, String key, Map<String, Object> input, StartOptions options) { throw off(); }
    @Override public List<Map<String, Object>> bots(String search, String document) { throw off(); }
    @Override public Map<String, Object> get(String runId) { throw off(); }
    @Override public boolean busy(String workflow) { throw off(); }
    @Override public Map<String, Object> pause(String runId) { throw off(); }
    @Override public Map<String, Object> resume(String runId) { throw off(); }
    @Override public Map<String, Object> stop(String runId) { throw off(); }
    @Override public Map<String, Object> updateData(String runId, long expectedRevision, Map<String, Object> data) { throw off(); }

    private static BaobabConfigurationException off() { return new BaobabConfigurationException(OFF); }
}
