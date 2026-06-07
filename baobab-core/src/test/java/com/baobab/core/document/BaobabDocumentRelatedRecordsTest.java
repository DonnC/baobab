package com.baobab.core.document;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabDocumentRelatedRecordsTest {

    @Test
    void shouldQueueFluentOperationalRecords() {
        GenericDocument document = new GenericDocument();

        GenericDocument sameDocument = document
                .addComment("Comment", "Looks good", "alice")
                .attachFile("kyc.pdf", "s3://files/kyc.pdf", true)
                .recordWorkflowAction("Approve", "Draft", "Approved", "alice");

        assertThat(sameDocument).isSameAs(document);
        assertThat(document.getPendingRelatedDocuments()).hasSize(3);
        assertThat(document.getPendingRelatedDocuments().get(0).resourceName()).isEqualTo("Comment");
        assertThat(document.getPendingRelatedDocuments().get(1).resourceName()).isEqualTo("File");
        assertThat(document.getPendingRelatedDocuments().get(2).resourceName()).isEqualTo("WorkflowAction");
    }
}
