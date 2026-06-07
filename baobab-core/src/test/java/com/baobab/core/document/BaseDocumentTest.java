package com.baobab.core.document;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabDocumentTest {

    @Test
    void shouldExposeDataMapThroughDocumentContract() {
        // GenericDocument is the concrete, publicly-instantiable BaobabDocument for
        // dynamic use
        GenericDocument document = new GenericDocument();

        document.getData().put("status", "Draft");
        document.getData().put("priority", "High");

        assertThat(document.getData()).containsEntry("status", "Draft");
        assertThat(document.getData()).containsEntry("priority", "High");
    }
}
