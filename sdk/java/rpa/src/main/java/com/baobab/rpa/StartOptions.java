package com.baobab.rpa;

/**
 * Optional context for starting a run.
 *
 * @param referenceType the document type the run works on, such as {@code Invoice}
 * @param reference     that document's name or id; the caller must be allowed to write it
 * @param parentRun     the run starting this one, for a sub-process or one item of a batch
 */
public record StartOptions(String referenceType, String reference, String parentRun) {
    public static final StartOptions NONE = new StartOptions(null, null, null);

    public static StartOptions about(String documentType, String name) { return new StartOptions(documentType, name, null); }

    public static StartOptions childOf(String parentRun) { return new StartOptions(null, null, parentRun); }

    public StartOptions withParent(String run) { return new StartOptions(referenceType, reference, run); }
}
