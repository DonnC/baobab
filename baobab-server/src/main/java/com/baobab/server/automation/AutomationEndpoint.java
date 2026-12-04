package com.baobab.server.automation;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import java.util.Map;

abstract class AutomationEndpoint {
    @ExceptionHandler(com.baobab.core.automation.AutomationException.class)
    public org.springframework.http.ResponseEntity<Map<String,String>> automation(com.baobab.core.automation.AutomationException exception) {
        var status = exception.effect() == com.baobab.core.automation.AutomationException.Effect.NONE ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
        return org.springframework.http.ResponseEntity.status(status).body(Map.of("code", exception.code(), "message", exception.getMessage()));
    }
    @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String,String> invalid(IllegalArgumentException exception) { return Map.of("message",exception.getMessage()); }
    @ExceptionHandler(IllegalStateException.class) @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String,String> conflict(IllegalStateException exception) { return Map.of("message",exception.getMessage()); }
}
