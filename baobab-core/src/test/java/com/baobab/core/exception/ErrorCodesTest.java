package com.baobab.core.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class ErrorCodesTest {
    private static final ErrorCode OVER_LIMIT = new ErrorCode("LOAN-10", "OVER_LIMIT", 409, "Above the limit.", "Lower it.");

    @Test
    void holdsBaobabsCodesAndThoseOfApps() {
        ErrorCodes codes = new ErrorCodes(List.of(() -> List.of(OVER_LIMIT)));
        assertThat(codes.find("bb 32")).contains(BaobabErrors.CHANGED);
        assertThat(codes.find("loan-10")).contains(OVER_LIMIT);
        assertThat(codes.find("LOAN-11")).isEmpty();
        BaobabException failure = OVER_LIMIT.failure("Up to 10,000.");
        assertThat(failure.getErrorCode()).isEqualTo("LOAN-10");
        assertThat(failure.getStatusCode()).isEqualTo(409);
    }

    @Test
    void refusesAPrefixTwoAppsShareAndBaobabsOwn() {
        ErrorCode other = new ErrorCode("LOAN-11", "OTHER", 409, "Other.", "");
        assertThatThrownBy(() -> new ErrorCodes(List.of(() -> List.of(OVER_LIMIT), () -> List.of(other)))).hasMessageContaining("already used");
        ErrorCode ours = new ErrorCode("BB-98", "OURS", 409, "Ours.", "");
        assertThatThrownBy(() -> new ErrorCodes(List.of(() -> List.of(ours)))).hasMessageContaining("Baobab");
        assertThatThrownBy(() -> new ErrorCode("loan10", "X", 409, "X.", "")).isInstanceOf(BaobabConfigurationException.class);
    }

    @Test
    void separatesCausesThatShareACode() {
        var disabled = new BaobabAiException(BaobabAiException.Reason.DISABLED, "Off");
        assertThat(disabled.getErrorCode()).isEqualTo("BB-60");
        assertThat(disabled.getErrorReason()).isEqualTo("DISABLED");
    }
}
