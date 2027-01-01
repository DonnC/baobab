package com.baobab.core.document;

import com.baobab.core.utils.BaobabJsonUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StageTest {

    @Test
    void aFinalDocumentWithoutAWorkflowIsDraftThenSubmittedThenCancelled() {
        assertTrue(new Stage(Stage.Progress.NONE, null, true, 0, false).isDraft());
        Stage submitted = new Stage(Stage.Progress.NONE, null, true, 1, false);
        assertTrue(submitted.isSubmitted());
        assertFalse(submitted.isDraft() || submitted.isFinished() || submitted.hasWorkflow());
        Stage cancelled = new Stage(Stage.Progress.NONE, null, true, 2, false);
        assertTrue(cancelled.isCancelled() && cancelled.isFinished());
        assertTrue(new Stage(Stage.Progress.NONE, null, true, 0, true).isAmendment());
    }

    @Test
    void aPlainRecordIsNoneOfThem() {
        Stage plain = Stage.plain();
        assertFalse(plain.isDraft() || plain.isSubmitted() || plain.isCancelled() || plain.isApproved() || plain.isFinished());
    }

    @Test
    void aWorkflowStepDecidesDraftAndAnApprovedEndThatSubmitsIsBoth() {
        assertFalse(new Stage(Stage.Progress.IN_REVIEW, "Review", true, 0, false).isDraft());
        Stage approved = new Stage(Stage.Progress.APPROVED, "Paid", true, 1, false);
        assertTrue(approved.isApproved() && approved.isSubmitted() && approved.isFinished());
        assertTrue(new Stage(Stage.Progress.DONE, "Closed", false, 0, false).isFinished());
    }

    @Test
    void jsonUsesLowerCaseWords() {
        String json = BaobabJsonUtils.toJson(new Stage(Stage.Progress.IN_REVIEW, "Credit Committee", false, 0, false));
        assertEquals("{\"progress\":\"in_review\",\"state\":\"Credit Committee\",\"final_document\":false,\"docstatus\":0,\"amendment\":false}", json);
    }
}
