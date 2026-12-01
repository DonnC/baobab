package com.baobab.core.automation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Repository snapshot. Callers receive detached snapshots, never mutable live state. */
public final class AutomationRun {
    public enum State { READY, RUNNING, QUIESCING, WAITING, BLOCKED, PAUSED, RECONCILING, COMPLETED, FAILED, STOPPED }
    public enum Control { RUN, PAUSE, STOP }
    public String id, tenant, actor, submissionDigest, node, visitId, operationKey, waitKey, wakeAt, reason;
    public String createdAt, updatedAt, retryAt, deadlineAt;
    public String instanceKey;
    public List<Evidence> evidence = new ArrayList<>();
    public record Evidence(String messageId, String digest, String kind, String title, String reference,
                           String node, String at, String worker) {}
    public int visitRetries;
    public long checkpointSequence;
    public Map<String, String> checkpointReceipts = new LinkedHashMap<>(), lateEvidence = new LinkedHashMap<>();
    public Map<String, String> eventExpiry = new LinkedHashMap<>();
    public List<Delivery> deliveries = new ArrayList<>();
    public record Delivery(String id, String destination, Map<String, Object> payload, String state,
                           int attempts, String retryAt, String owner, String leaseUntil) {}
    public long revision;
    public AutomationDefinition definition;
    public State state = State.READY;
    public State resumeState;
    public Control control = Control.RUN;
    public Map<String, Object> input = new LinkedHashMap<>(), checkpoint = new LinkedHashMap<>();
    public Map<String, Object> data = new LinkedHashMap<>();
    public Map<String, Map<String, Object>> outputs = new LinkedHashMap<>();
    public List<Assignment> attempts = new ArrayList<>();
    public Map<String, String> receipts = new LinkedHashMap<>(), events = new LinkedHashMap<>();
    public Map<String, String> releases = new LinkedHashMap<>();
    public Set<String> consumedEvents = new LinkedHashSet<>();
    public List<Map<String, Object>> history = new ArrayList<>();
    public Assignment active;
    public Assignment resourceOwner;
    public String resource;
    public String resourceProvider;
    public StepResult pendingResult;
    public StepResult rejectedResult;
    public Map<String, StepResult> lateResults = new LinkedHashMap<>();
    public record Assignment(String id, String worker, String incarnation, String implementation,
                             String operationKey, String expiresAt) {}
}
