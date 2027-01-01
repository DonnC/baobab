package com.baobab.core.document;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * Where a record stands, in the framework's words rather than its workflow's state names. One workflow's approving end
 * may be called "Approved", another's "Paid" or "Closed"; {@link #isApproved()} is true for both. Works for records with
 * a workflow, final documents (submit, cancel, amend), both, or neither.
 *
 * <pre>
 * Stage stage = Baobab.stage(request);
 * if (stage.isApproved()) ...                  // finished at an approving end
 * if (stage.isInReview()) ...                  // with approvers now
 * if (stage.isCancelled()) ...                 // a cancelled final document
 * stage.stateName();                           // "Paid", when you need the workflow's own name
 *
 * // in a hook: true only on the save that moved the record there
 * if (context.became(Stage::isApproved)) openAccount(request);
 * </pre>
 *
 * @param progress  where the record is in its workflow; {@link Progress#NONE} when its document has no workflow
 * @param state     the workflow state's own name, or null without a workflow
 * @param finalType whether its document is a final document (submit, cancel, amend)
 * @param docstatus 0 draft, 1 submitted, 2 cancelled; always 0 for other documents
 * @param amendment whether this record is an amended copy of a cancelled one
 */
public record Stage(Progress progress, @Nullable String state, @JsonProperty("final_document") boolean finalType,
                    int docstatus, boolean amendment) {

    /** Where a record is in its workflow, from the kind of its state, never from the state's name. */
    public enum Progress {
        /** The document has no workflow. */
        @JsonProperty("none") NONE,
        /** With its maker, not sent yet. */
        @JsonProperty("draft") DRAFT,
        /** With approvers. */
        @JsonProperty("in_review") IN_REVIEW,
        /** Sent back to its maker to change. */
        @JsonProperty("returned") RETURNED,
        /** Finished at an approving end. */
        @JsonProperty("approved") APPROVED,
        /** Finished at a rejecting end. */
        @JsonProperty("rejected") REJECTED,
        /** Finished at an end that neither approves nor rejects. */
        @JsonProperty("done") DONE
    }

    /** A record whose document has neither a workflow nor final-document steps. */
    public static Stage plain() {
        return new Stage(Progress.NONE, null, false, 0, false);
    }

    /** Whether its document has a workflow. */
    @JsonIgnore
    public boolean hasWorkflow() {
        return progress != Progress.NONE;
    }

    /**
     * Not sent or submitted yet: in its workflow's first state (or back there), or an unsubmitted final document without
     * a workflow. False for records of documents with neither.
     */
    @JsonIgnore
    public boolean isDraft() {
        if (hasWorkflow()) return progress == Progress.DRAFT;
        return finalType && docstatus == 0;
    }

    /** With approvers now. */
    @JsonIgnore
    public boolean isInReview() {
        return progress == Progress.IN_REVIEW;
    }

    /** Sent back to its maker to change. */
    @JsonIgnore
    public boolean isReturned() {
        return progress == Progress.RETURNED;
    }

    /** Its workflow finished at an approving end. */
    @JsonIgnore
    public boolean isApproved() {
        return progress == Progress.APPROVED;
    }

    /** Its workflow finished at a rejecting end. */
    @JsonIgnore
    public boolean isRejected() {
        return progress == Progress.REJECTED;
    }

    /** A submitted final document. */
    @JsonIgnore
    public boolean isSubmitted() {
        return finalType && docstatus == 1;
    }

    /** A cancelled final document. */
    @JsonIgnore
    public boolean isCancelled() {
        return finalType && docstatus == 2;
    }

    /** An amended copy of a cancelled final document. */
    @JsonIgnore
    public boolean isAmendment() {
        return amendment;
    }

    /** At any end: its workflow finished (approved, rejected or done), or a cancelled final document. */
    @JsonIgnore
    public boolean isFinished() {
        return progress == Progress.APPROVED || progress == Progress.REJECTED || progress == Progress.DONE || isCancelled();
    }

    /** The workflow state's own name, or null without a workflow. */
    @JsonIgnore
    public @Nullable String stateName() {
        return state;
    }
}
