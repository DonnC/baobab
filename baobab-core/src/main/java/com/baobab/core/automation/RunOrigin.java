package com.baobab.core.automation;

/**
 * Where a run comes from: the run that started it (a sub-process, or one item of a batch) and the business
 * document it works on, by document type and id. Every part is optional.
 */
public record RunOrigin(String parentRun, String referenceType, String referenceId) {
    public static final RunOrigin NONE = new RunOrigin(null, null, null);

    public RunOrigin {
        if (parentRun != null && (parentRun.isBlank() || parentRun.length() > 36))
            throw new AutomationValidationException("INVALID_PARENT_RUN", "The parent run must be a run id");
        if ((referenceType == null) != (referenceId == null))
            throw new AutomationValidationException("INVALID_REFERENCE", "A reference needs both a document type and a document");
        if (referenceType != null && (referenceType.isBlank() || referenceType.length() > 140 || referenceId.isBlank() || referenceId.length() > 200))
            throw new AutomationValidationException("INVALID_REFERENCE", "Reference document type or id is too long or empty");
    }

    public static RunOrigin child(String parentRun) { return new RunOrigin(parentRun, null, null); }

    public static RunOrigin reference(String documentType, String documentId) { return new RunOrigin(null, documentType, documentId); }

    public RunOrigin withParent(String run) { return new RunOrigin(run, referenceType, referenceId); }
}
