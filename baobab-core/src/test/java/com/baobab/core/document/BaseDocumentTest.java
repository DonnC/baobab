package com.baobab.core.document;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BaseDocumentTest {

    @Test
    void shouldExposeDataMapThroughDocumentContract() {
        TestDocument document = new TestDocument();

        document.setValue("status", "Draft");
        document.setValue("priority", "High");

        assertThat(document.getValue("status")).isEqualTo("Draft");
        assertThat(document.getData()).containsEntry("priority", "High");
    }

    private static final class TestDocument extends BaseDocument {
    }
}
