package com.baobab.core.automation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A detached snapshot of one run. Changing it changes nothing until the engine saves it through the store.
 *
 * <p>Receipts, events and history live in their own tables. {@link #history}, {@link #consumedEvents} and
 * {@link #lateResults} are filled only when a run is read for display, and {@link #history} collects the
 * entries a change appends.
 */
public final class AutomationRun {
    public enum State { READY, RUNNING, QUIESCING, WAITING, BLOCKED, PAUSED, RECONCILING, COMPLETED, FAILED, STOPPED }
    public enum Control { RUN, PAUSE, STOP }

    public record Evidence(String messageId, String digest, String kind, String title, String reference,
                           String node, String at, String worker) {}
    public record Delivery(String id, String destination, Map<String, Object> payload, String state,
                           int attempts, String retryAt, String owner, String leaseUntil) {}
    public record Assignment(String id, String worker, String incarnation, String implementation,
                             String operationKey, String expiresAt) {}

    // Identity
    public String id, tenant, actor, instanceKey, submissionDigest;
    public AutomationDefinition definition;
    /** The run that started this one, and the first run of the chain; both null for a run started directly. */
    public String parentRun, rootRun;
    /** The business document this run works on, when there is one. */
    public String referenceType, referenceId;

    // Progress
    public State state = State.READY;
    public State resumeState;
    public Control control = Control.RUN;
    public String node, visitId, operationKey, reason;
    public int visitRetries;
    public long checkpointSequence;
    public long revision;
    public String waitKey, wakeAt, retryAt, deadlineAt;
    public String createdAt, updatedAt;

    // Data
    public Map<String, Object> input = new LinkedHashMap<>();
    public Map<String, Object> data = new LinkedHashMap<>();
    public Map<String, Object> checkpoint = new LinkedHashMap<>();
    public Map<String, Map<String, Object>> outputs = new LinkedHashMap<>();

    // Ownership
    public Assignment active;
    public Assignment resourceOwner;
    public String resource;
    public String resourceProvider;
    public StepResult pendingResult;
    public StepResult rejectedResult;

    // Child records
    public List<Assignment> attempts = new ArrayList<>();
    public List<Delivery> deliveries = new ArrayList<>();
    public List<Evidence> evidence = new ArrayList<>();
    public List<Map<String, Object>> history = new ArrayList<>();
    public Set<String> consumedEvents = new LinkedHashSet<>();
    public Map<String, StepResult> lateResults = new LinkedHashMap<>();
}
