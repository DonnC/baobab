package com.baobab.core.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.baobab.core.context.BaobabExecution;
import org.junit.jupiter.api.Test;

class BaobabReferenceTest {

    @Test
    void namesRequestsAndJobsWithoutLettersPeopleMisread() {
        assertThat(BaobabReference.request()).matches("REQ-\\d{6}-[0-9A-HJKMNP-TV-Z]{8}").isNotEqualTo(BaobabReference.request());
        assertThat(BaobabReference.job()).startsWith("JOB-");
        assertThat(BaobabReference.issue("9f3a21c7aa00bb11")).isEqualTo("ISS-9F3A21C7");
    }

    @Test
    void findsAReferenceInWhatPeoplePaste() {
        assertThat(BaobabReference.find("Something went wrong. Reference: REQ-261216-7K4M2QXP.")).contains("REQ-261216-7K4M2QXP");
        assertThat(BaobabReference.find("req 261216 7k4m2qxp")).contains("REQ-261216-7K4M2QXP");
        assertThat(BaobabReference.find("JOB-261216-OIL00000")).contains("JOB-261216-01100000");
        assertThat(BaobabReference.find("iss-9f3a21c7")).contains("ISS-9F3A21C7");
        assertThat(BaobabReference.find("ERR-RES-007")).isEmpty();
        assertThat(BaobabReference.find(null)).isEmpty();
    }

    @Test
    void knowsTheRunningWork() {
        var state = AuditExecutionContext.job();
        BaobabExecution.current().withAudit(state).run(() ->
                assertThat(BaobabReference.current()).contains(state.requestId));
    }
}
