package com.baobab.server.automation;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.server.api.BaobabProblem;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;

/** A run that is not in the right state answers 409; every other failure is handled as everywhere else. */
abstract class AutomationEndpoint {

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ProblemDetail> conflict(IllegalStateException exception) {
        return BaobabProblem.response(HttpStatus.CONFLICT, exception.getMessage(), BaobabErrors.CHANGED);
    }
}
