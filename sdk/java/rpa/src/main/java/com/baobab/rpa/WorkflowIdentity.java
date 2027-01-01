package com.baobab.rpa;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import com.baobab.core.automation.AutomationValidationException;
import java.net.URL;

/** Read the version once from the app manifest or standalone workflow descriptor. */
public record WorkflowIdentity(String name, String version) {
    public WorkflowIdentity {
        if (name == null || !name.matches("[a-zA-Z0-9_.-]{1,120}") || version == null || !version.matches("[a-zA-Z0-9_.+\\-]{1,200}"))
            throw new AutomationValidationException("INVALID_WORKFLOW_IDENTITY", "Workflow name and version are required");
    }
    public String step(String name) { return this.name + "." + name + "@" + version; }
    /** Another bot in the same app, sharing the app's version: {@code identity.named("task-research")}. */
    public WorkflowIdentity named(String workflow) { return new WorkflowIdentity(workflow, version); }
    public static WorkflowIdentity forApp(Class<?> anchor) {
        try {
            var location = anchor.getProtectionDomain().getCodeSource().getLocation();
            var manifest = location.toString().endsWith(".jar")
                ? new URL("jar:" + location + "!/baobab-app.json") : new URL(location, "baobab-app.json");
            return fromManifest(manifest.openStream());
        } catch (IOException failure) {
            throw new AutomationValidationException("INVALID_MANIFEST", "Cannot locate the app manifest");
        }
    }
    public static WorkflowIdentity fromManifest(InputStream source) {
        try (source) {
            var json = new ObjectMapper().readTree(source);
            return new WorkflowIdentity(json.path("app_id").asText(), json.path("version").asText());
        } catch (IOException failure) {
            throw new AutomationValidationException("INVALID_MANIFEST", "Cannot read automation app identity");
        }
    }
}
