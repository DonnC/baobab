package com.baobab.server.api;

import com.baobab.core.exception.BaobabValidationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Keeps early generic API failures predictable for both humans and automated
 * clients while the broader Baobab error contract is still evolving.
 */
@RestControllerAdvice
public class BaobabApiExceptionHandler {

    @ExceptionHandler(BaobabValidationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, Object> handleValidation(BaobabValidationException exception) {
        return Map.of(
                "error", "validation_error",
                "message", exception.getMessage()
        );
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, Object> handleBadRequest(IllegalArgumentException exception) {
        return Map.of(
                "error", "bad_request",
                "message", exception.getMessage()
        );
    }

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, Object> handleNotFound(NoSuchElementException exception) {
        return Map.of(
                "error", "not_found",
                "message", exception.getMessage()
        );
    }
}
