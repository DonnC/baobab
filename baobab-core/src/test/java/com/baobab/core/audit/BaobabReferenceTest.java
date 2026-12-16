package com.baobab.core.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.baobab.core.context.BaobabExecution;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class BaobabReferenceTest {

    @RepeatedTest(50)
    void isShortAndFoundAgain() {
        String reference = BaobabReference.next();
        assertThat(reference).matches("[0-9A-HJKMNP-TV-Z]{6}").matches(".*\\d.*").matches(".*[A-Z].*");
        assertThat(BaobabReference.find("It failed. (BB-90, " + reference.toLowerCase() + ")")).contains(reference);
    }

    @Test
    void isNotMistakenForWordsNumbersOrRecordNames() {
        assertThat(BaobabReference.find("Server failed with 123456 errors on TSK-2026-00001")).isEmpty();
        assertThat(BaobabReference.find("BB-32")).isEmpty();
        assertThat(BaobabReference.find(null)).isEmpty();
        assertThat(BaobabReference.find("7KOM2L")).contains("7K0M21");
        assertThat(BaobabReference.find("iss-9f3a21c7")).contains("ISS-9F3A21C7");
        assertThat(BaobabReference.issue("9f3a21c7aa00bb11")).isEqualTo("ISS-9F3A21C7");
    }

    @Test
    void knowsTheRunningWork() {
        var state = AuditExecutionContext.job();
        BaobabExecution.current().withAudit(state).run(() ->
                assertThat(BaobabReference.current()).contains(state.requestId));
    }
}
